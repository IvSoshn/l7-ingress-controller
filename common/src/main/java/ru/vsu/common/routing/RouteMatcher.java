package ru.vsu.common.routing;

import ru.vsu.common.config.BackendConfig;
import ru.vsu.common.config.Match;
import ru.vsu.common.config.MirrorConfig;
import ru.vsu.common.config.PathMatch;
import ru.vsu.common.config.RateLimitConfig;
import ru.vsu.common.config.RouteConfig;
import ru.vsu.common.config.RouteDefinition;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Compiles a {@link RouteConfig} into an immutable, thread-safe matcher.
 *
 * <p>Lookup uses three indexes: a hash map for exact paths, a segment trie for prefixes and a
 * small list of pre-compiled regexes. Only candidates from these indexes are then filtered by
 * method/header/query/cookie conditions, so the common case does not scan every route.</p>
 *
 * <p>Precedence (highest first): exact path, longest prefix, regex. Header/query/cookie/method
 * conditions add specificity, so a header-constrained route wins over a generic route with the
 * same path prefix. {@code priority} is the final tie-breaker.</p>
 */
public final class RouteMatcher {
    private final Map<String, List<CompiledRoute>> exact;
    private final PrefixTrie prefixTrie;
    private final List<CompiledRoute> regexRoutes;
    private final List<CompiledRoute> allRoutes;

    private RouteMatcher(Map<String, List<CompiledRoute>> exact,
                         PrefixTrie prefixTrie,
                         List<CompiledRoute> regexRoutes,
                         List<CompiledRoute> allRoutes) {
        this.exact = exact;
        this.prefixTrie = prefixTrie;
        this.regexRoutes = regexRoutes;
        this.allRoutes = allRoutes;
    }

    public static RouteMatcher compile(RouteConfig config) {
        if (config == null || config.getRoutes() == null) {
            return new RouteMatcher(Map.of(), new PrefixTrie(), List.of(), List.of());
        }
        Map<String, List<CompiledRoute>> exact = new HashMap<>();
        PrefixTrie trie = new PrefixTrie();
        List<CompiledRoute> regexRoutes = new ArrayList<>();
        List<CompiledRoute> all = new ArrayList<>();
        Set<String> ids = new HashSet<>();

        for (RouteDefinition definition : config.getRoutes()) {
            CompiledRoute route = compileRoute(definition, config);
            if (!ids.add(route.id())) {
                throw new IllegalArgumentException("Duplicate route id: " + route.id());
            }
            all.add(route);
            switch (route.pathType()) {
                case EXACT -> exact.computeIfAbsent(route.exactPath(), ignored -> new ArrayList<>()).add(route);
                case PREFIX -> trie.add(route.prefix(), route);
                case REGEX -> regexRoutes.add(route);
            }
        }
        return new RouteMatcher(Map.copyOf(exact), trie, List.copyOf(regexRoutes), List.copyOf(all));
    }

    private static CompiledRoute compileRoute(RouteDefinition definition, RouteConfig config) {
        if (definition == null) {
            throw new IllegalArgumentException("Route must not be null");
        }
        if (definition.getId() == null || definition.getId().isBlank()) {
            throw new IllegalArgumentException("Every route must have an id");
        }
        Match match = definition.getMatch();
        if (match == null || match.getPath() == null) {
            throw new IllegalArgumentException("Route '" + definition.getId() + "' has no path match");
        }
        PathMatch path = match.getPath();
        int configured = (path.getExact() != null ? 1 : 0)
                + (path.getPrefix() != null ? 1 : 0)
                + (path.getRegex() != null ? 1 : 0);
        if (configured != 1) {
            throw new IllegalArgumentException("Route '" + definition.getId()
                    + "' must set exactly one of path.exact, path.prefix, path.regex");
        }

        CompiledRoute.PathType type;
        String exactPath = null;
        String prefix = null;
        int prefixSegments = 0;
        Pattern regex = null;
        if (path.getExact() != null) {
            type = CompiledRoute.PathType.EXACT;
            exactPath = Paths.normalize(path.getExact());
        } else if (path.getPrefix() != null) {
            type = CompiledRoute.PathType.PREFIX;
            prefix = Paths.normalize(path.getPrefix());
            prefixSegments = Paths.segments(prefix).length;
        } else {
            type = CompiledRoute.PathType.REGEX;
            try {
                regex = Pattern.compile(path.getRegex());
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("Route '" + definition.getId()
                        + "' has an invalid regex: " + e.getMessage(), e);
            }
        }

        BackendConfig backend = definition.getBackend();
        if (backend == null || backend.getUrl() == null || backend.getUrl().isBlank()) {
            throw new IllegalArgumentException("Route '" + definition.getId() + "' has no backend.url");
        }
        URI backendUri = parseUri(backend.getUrl(), definition.getId());
        if (backendUri.getScheme() == null || backendUri.getHost() == null) {
            throw new IllegalArgumentException("Route '" + definition.getId()
                    + "' backend.url must be an absolute http(s) URL");
        }
        int defaultTimeout = config.getDefaults() == null ? 2_000 : config.getDefaults().getBackendTimeoutMs();
        int timeout = backend.getTimeoutMs() > 0 ? backend.getTimeoutMs() : defaultTimeout;

        MirrorConfig defaultMirror = config.getDefaults() == null ? null : config.getDefaults().getMirror();
        MirrorConfig mirror = mergeMirror(defaultMirror, definition.getMirror());
        boolean mirrorEnabled = mirror != null && Boolean.TRUE.equals(mirror.getEnabled());
        double ratio = mirror == null || mirror.getRatio() == null ? 0.0 : mirror.getRatio();
        if (ratio < 0.0 || ratio > 1.0) {
            throw new IllegalArgumentException("Route '" + definition.getId()
                    + "' mirror.ratio must be between 0 and 1");
        }
        int mirrorTimeout = mirror == null || mirror.getTimeoutMs() == null ? 1_000 : mirror.getTimeoutMs();
        URI mirrorUri = mirror == null || mirror.getUrl() == null || mirror.getUrl().isBlank()
                ? backendUri : parseUri(mirror.getUrl(), definition.getId());
        String mirrorPath = mirror == null ? null : mirror.getPath();

        RateLimitConfig defaultRateLimit = config.getDefaults() == null ? null : config.getDefaults().getRateLimit();
        RateLimitConfig rateLimit = mergeRateLimit(defaultRateLimit, definition.getRateLimit());
        int rps = rateLimit == null || rateLimit.getRps() == null ? 0 : rateLimit.getRps();
        int burst = rateLimit == null || rateLimit.getBurst() == null ? Math.max(rps, 1) : rateLimit.getBurst();
        if (rps < 0 || burst < 0) {
            throw new IllegalArgumentException("Route '" + definition.getId()
                    + "' rate limit values must be non-negative");
        }

        Set<String> methods = Collections.emptySet();
        if (definition.getMethods() != null && !definition.getMethods().isEmpty()) {
            Set<String> upper = new HashSet<>();
            for (String method : definition.getMethods()) {
                if (method != null && !method.isBlank()) {
                    upper.add(method.toUpperCase(Locale.ROOT));
                }
            }
            methods = Set.copyOf(upper);
        }

        return new CompiledRoute(
                definition,
                type,
                exactPath,
                prefix,
                prefixSegments,
                regex,
                methods,
                backendUri,
                timeout,
                backend.getStripPrefix(),
                mirrorEnabled,
                ratio,
                mirrorUri,
                mirrorPath,
                mirrorTimeout,
                rps,
                burst
        );
    }

    private static MirrorConfig mergeMirror(MirrorConfig defaults, MirrorConfig override) {
        if (defaults == null && override == null) {
            return null;
        }
        MirrorConfig merged = new MirrorConfig();
        if (defaults != null) {
            merged.setEnabled(defaults.getEnabled());
            merged.setRatio(defaults.getRatio());
            merged.setUrl(defaults.getUrl());
            merged.setPath(defaults.getPath());
            merged.setTimeoutMs(defaults.getTimeoutMs());
        }
        if (override != null) {
            if (override.getEnabled() != null) merged.setEnabled(override.getEnabled());
            if (override.getRatio() != null) merged.setRatio(override.getRatio());
            if (override.getUrl() != null) merged.setUrl(override.getUrl());
            if (override.getPath() != null) merged.setPath(override.getPath());
            if (override.getTimeoutMs() != null) merged.setTimeoutMs(override.getTimeoutMs());
        }
        return merged;
    }

    private static RateLimitConfig mergeRateLimit(RateLimitConfig defaults, RateLimitConfig override) {
        if (defaults == null && override == null) {
            return null;
        }
        RateLimitConfig merged = new RateLimitConfig();
        if (defaults != null) {
            merged.setRps(defaults.getRps());
            merged.setBurst(defaults.getBurst());
        }
        if (override != null) {
            if (override.getRps() != null) merged.setRps(override.getRps());
            if (override.getBurst() != null) merged.setBurst(override.getBurst());
        }
        return merged;
    }

    private static URI parseUri(String value, String routeId) {
        try {
            return new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Route '" + routeId + "' has an invalid URL: " + value, e);
        }
    }

    public Optional<RouteMatch> match(RequestInfo request) {
        String path = Paths.normalize(request.path());
        List<CompiledRoute> candidates = new ArrayList<>();
        List<CompiledRoute> exactMatches = exact.get(path);
        if (exactMatches != null) {
            candidates.addAll(exactMatches);
        }
        candidates.addAll(prefixTrie.match(path));
        for (CompiledRoute route : regexRoutes) {
            if (route.regex().matcher(path).matches()) {
                candidates.add(route);
            }
        }

        RouteMatch best = null;
        for (CompiledRoute route : candidates) {
            if (!route.pathMatches(path) || !nonPathMatches(route, request)) {
                continue;
            }
            int score = score(route, path);
            if (best == null || score > best.score()) {
                best = new RouteMatch(route, route.pathType().name().toLowerCase(Locale.ROOT), score);
            }
        }
        return Optional.ofNullable(best);
    }

    private static boolean nonPathMatches(CompiledRoute route, RequestInfo request) {
        if (!route.methods().isEmpty() && !route.methods().contains(request.method())) {
            return false;
        }
        Match match = route.definition().getMatch();
        if (match.getHeaders() != null && !match.getHeaders().isEmpty()) {
            for (Map.Entry<String, String> expected : match.getHeaders().entrySet()) {
                if (!headerContains(request, expected.getKey(), expected.getValue())) {
                    return false;
                }
            }
        }
        if (match.getQuery() != null && !match.getQuery().isEmpty()) {
            for (Map.Entry<String, String> expected : match.getQuery().entrySet()) {
                List<String> values = request.query().get(expected.getKey());
                if (values == null || values.stream().noneMatch(expected.getValue()::equals)) {
                    return false;
                }
            }
        }
        if (match.getCookies() != null && !match.getCookies().isEmpty()) {
            for (Map.Entry<String, String> expected : match.getCookies().entrySet()) {
                if (!expected.getValue().equals(request.cookies().get(expected.getKey()))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean headerContains(RequestInfo request, String name, String expected) {
        for (Map.Entry<String, List<String>> header : request.headers().entrySet()) {
            if (header.getKey() != null && header.getKey().equalsIgnoreCase(name)) {
                return header.getValue() != null && header.getValue().stream().anyMatch(expected::equals);
            }
        }
        return false;
    }

    private static int score(CompiledRoute route, String path) {
        int score = switch (route.pathType()) {
            case EXACT -> 100_000;
            case PREFIX -> 10_000 + route.prefixSegments() * 100;
            case REGEX -> 5_000;
        };
        Match match = route.definition().getMatch();
        score += size(match.getHeaders()) * 50;
        score += size(match.getQuery()) * 40;
        score += size(match.getCookies()) * 30;
        if (!route.methods().isEmpty()) {
            score += 10;
        }
        score += route.definition().getPriority();
        return score;
    }

    private static int size(Map<?, ?> map) {
        return map == null ? 0 : map.size();
    }

    public List<CompiledRoute> routes() {
        return allRoutes;
    }
}
