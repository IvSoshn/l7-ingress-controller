package ru.vsu.common.routing;

import org.junit.jupiter.api.Test;
import ru.vsu.common.config.BackendConfig;
import ru.vsu.common.config.Defaults;
import ru.vsu.common.config.Match;
import ru.vsu.common.config.MirrorConfig;
import ru.vsu.common.config.PathMatch;
import ru.vsu.common.config.RouteConfig;
import ru.vsu.common.config.RouteDefinition;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouteMatcherTest {

    @Test
    void exactRouteWinsOverPrefix() {
        RouteMatcher matcher = RouteMatcher.compile(config(
                route("prefix", p -> p.setPrefix("/api"), "http://a"),
                route("exact", p -> p.setExact("/api/predict"), "http://b")
        ));

        RouteMatch match = matcher.match(request("GET", "/api/predict", Map.of(), Map.of(), Map.of())).orElseThrow();

        assertEquals("exact", match.route().id());
        assertEquals("exact", match.matchedBy());
    }

    @Test
    void prefixMatchesOnlyOnSegmentBoundary() {
        RouteMatcher matcher = RouteMatcher.compile(config(
                route("api", p -> p.setPrefix("/api/predict"), "http://a")
        ));

        assertTrue(matcher.match(request("GET", "/api/predict", Map.of(), Map.of(), Map.of())).isPresent());
        assertTrue(matcher.match(request("GET", "/api/predict/42", Map.of(), Map.of(), Map.of())).isPresent());
        assertTrue(matcher.match(request("GET", "/api/predict/", Map.of(), Map.of(), Map.of())).isPresent());
        assertFalse(matcher.match(request("GET", "/api/predictXYZ", Map.of(), Map.of(), Map.of())).isPresent());
    }

    @Test
    void longestPrefixWins() {
        RouteMatcher matcher = RouteMatcher.compile(config(
                route("short", p -> p.setPrefix("/api"), "http://short"),
                route("long", p -> p.setPrefix("/api/predict"), "http://long")
        ));

        RouteMatch match = matcher.match(request("GET", "/api/predict/42", Map.of(), Map.of(), Map.of())).orElseThrow();

        assertEquals("long", match.route().id());
    }

    @Test
    void headerConstrainedRouteWinsForSamePrefix() {
        RouteDefinition generic = route("generic", p -> p.setPrefix("/api"), "http://generic");
        RouteDefinition beta = route("beta", p -> p.setPrefix("/api"), "http://beta");
        Match betaMatch = new Match();
        PathMatch betaPath = new PathMatch();
        betaPath.setPrefix("/api");
        betaMatch.setPath(betaPath);
        betaMatch.setHeaders(Map.of("X-User-Beta", "true"));
        beta.setMatch(betaMatch);

        RouteMatcher withHeaders = RouteMatcher.compile(config(generic, beta));
        RouteMatch match = withHeaders.match(request("GET", "/api/predict",
                Map.of("x-user-beta", List.of("true")), Map.of(), Map.of())).orElseThrow();
        assertEquals("beta", match.route().id());

        RouteMatch fallback = withHeaders.match(request("GET", "/api/predict",
                Map.of(), Map.of(), Map.of())).orElseThrow();
        assertEquals("generic", fallback.route().id());
    }

    @Test
    void regexRouteMatchesFullPath() {
        RouteMatcher matcher = RouteMatcher.compile(config(
                route("regex", p -> p.setRegex("/orders/[0-9]+"), "http://a")
        ));

        assertTrue(matcher.match(request("GET", "/orders/42", Map.of(), Map.of(), Map.of())).isPresent());
        assertFalse(matcher.match(request("GET", "/orders/abc", Map.of(), Map.of(), Map.of())).isPresent());
        assertFalse(matcher.match(request("GET", "/prefix/orders/42", Map.of(), Map.of(), Map.of())).isPresent());
    }

    @Test
    void queryAndCookieConditionsAreAnded() {
        RouteDefinition route = route("filtered", p -> p.setPrefix("/api"), "http://a");
        Match match = new Match();
        PathMatch path = new PathMatch();
        path.setPrefix("/api");
        match.setPath(path);
        match.setQuery(Map.of("version", "v2"));
        match.setCookies(Map.of("session", "beta"));
        route.setMatch(match);
        RouteMatcher matcher = RouteMatcher.compile(config(route));

        assertTrue(matcher.match(request("GET", "/api/x",
                Map.of(), Map.of("version", List.of("v2")), Map.of("session", "beta"))).isPresent());
        assertFalse(matcher.match(request("GET", "/api/x",
                Map.of(), Map.of("version", List.of("v1")), Map.of("session", "beta"))).isPresent());
        assertFalse(matcher.match(request("GET", "/api/x",
                Map.of(), Map.of("version", List.of("v2")), Map.of("session", "other"))).isPresent());
    }

    @Test
    void methodsAreEnforced() {
        RouteDefinition route = route("post-only", p -> p.setPrefix("/api"), "http://a");
        route.setMethods(List.of("post"));
        RouteMatcher matcher = RouteMatcher.compile(config(route));

        assertTrue(matcher.match(request("POST", "/api/x", Map.of(), Map.of(), Map.of())).isPresent());
        assertFalse(matcher.match(request("GET", "/api/x", Map.of(), Map.of(), Map.of())).isPresent());
    }

    @Test
    void defaultsAreInherited() {
        RouteConfig config = config(route("api", p -> p.setPrefix("/api"), "http://a"));
        MirrorConfig mirror = new MirrorConfig();
        mirror.setEnabled(true);
        mirror.setRatio(0.25);
        mirror.setTimeoutMs(250);
        config.getDefaults().setMirror(mirror);

        RouteMatcher matcher = RouteMatcher.compile(config);
        CompiledRoute compiled = matcher.match(request("GET", "/api/x", Map.of(), Map.of(), Map.of()))
                .orElseThrow().route();

        assertTrue(compiled.mirrorEnabled());
        assertEquals(0.25, compiled.mirrorRatio());
        assertEquals(250, compiled.mirrorTimeoutMs());
    }

    @Test
    void invalidConfigurationFailsFast() {
        RouteDefinition noBackend = route("broken", p -> p.setPrefix("/api"), null);
        assertThrows(IllegalArgumentException.class, () -> RouteMatcher.compile(config(noBackend)));

        RouteDefinition twoMatchers = route("broken", p -> {
            p.setPrefix("/api");
            p.setExact("/api");
        }, "http://a");
        assertThrows(IllegalArgumentException.class, () -> RouteMatcher.compile(config(twoMatchers)));

        RouteDefinition badRegex = route("broken", p -> p.setRegex("[a-"), "http://a");
        assertThrows(IllegalArgumentException.class, () -> RouteMatcher.compile(config(badRegex)));
    }

    private static RequestInfo request(String method, String path,
                                       Map<String, List<String>> headers,
                                       Map<String, List<String>> query,
                                       Map<String, String> cookies) {
        return new RequestInfo(method, path, headers, query, cookies);
    }

    private static RouteConfig config(RouteDefinition... routes) {
        RouteConfig config = new RouteConfig();
        config.setDefaults(new Defaults());
        config.setRoutes(List.of(routes));
        return config;
    }

    private static RouteDefinition route(String id, PathCustomizer customizer, String backendUrl) {
        RouteDefinition definition = new RouteDefinition();
        definition.setId(id);
        PathMatch path = new PathMatch();
        customizer.customize(path);
        Match match = new Match();
        match.setPath(path);
        definition.setMatch(match);
        if (backendUrl != null) {
            BackendConfig backend = new BackendConfig();
            backend.setUrl(backendUrl);
            definition.setBackend(backend);
        }
        return definition;
    }

    @FunctionalInterface
    private interface PathCustomizer {
        void customize(PathMatch path);
    }
}
