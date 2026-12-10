package ru.vsu.common.routing;

import ru.vsu.common.config.RouteDefinition;

import java.net.URI;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A route compiled once at configuration load time: regexes are pre-compiled and the
 * backend URI is parsed once, so the hot path performs no parsing or allocation-heavy work.
 */
public final class CompiledRoute {
    public enum PathType { EXACT, PREFIX, REGEX }

    private final RouteDefinition definition;
    private final PathType pathType;
    private final String exactPath;
    private final String prefix;
    private final int prefixSegments;
    private final Pattern regex;
    private final Set<String> methods;
    private final URI backendUri;
    private final int backendTimeoutMs;
    private final String stripPrefix;
    private final boolean mirrorEnabled;
    private final double mirrorRatio;
    private final URI mirrorUri;
    private final String mirrorPath;
    private final int mirrorTimeoutMs;
    private final int rateLimitRps;
    private final int rateLimitBurst;

    CompiledRoute(RouteDefinition definition,
                  PathType pathType,
                  String exactPath,
                  String prefix,
                  int prefixSegments,
                  Pattern regex,
                  Set<String> methods,
                  URI backendUri,
                  int backendTimeoutMs,
                  String stripPrefix,
                  boolean mirrorEnabled,
                  double mirrorRatio,
                  URI mirrorUri,
                  String mirrorPath,
                  int mirrorTimeoutMs,
                  int rateLimitRps,
                  int rateLimitBurst) {
        this.definition = definition;
        this.pathType = pathType;
        this.exactPath = exactPath;
        this.prefix = prefix;
        this.prefixSegments = prefixSegments;
        this.regex = regex;
        this.methods = methods;
        this.backendUri = backendUri;
        this.backendTimeoutMs = backendTimeoutMs;
        this.stripPrefix = stripPrefix;
        this.mirrorEnabled = mirrorEnabled;
        this.mirrorRatio = mirrorRatio;
        this.mirrorUri = mirrorUri;
        this.mirrorPath = mirrorPath;
        this.mirrorTimeoutMs = mirrorTimeoutMs;
        this.rateLimitRps = rateLimitRps;
        this.rateLimitBurst = rateLimitBurst;
    }

    public RouteDefinition definition() { return definition; }
    public PathType pathType() { return pathType; }
    public String exactPath() { return exactPath; }
    public String prefix() { return prefix; }
    public int prefixSegments() { return prefixSegments; }
    public Pattern regex() { return regex; }
    public Set<String> methods() { return methods; }
    public URI backendUri() { return backendUri; }
    public int backendTimeoutMs() { return backendTimeoutMs; }
    public String stripPrefix() { return stripPrefix; }
    public boolean mirrorEnabled() { return mirrorEnabled; }
    public double mirrorRatio() { return mirrorRatio; }
    public URI mirrorUri() { return mirrorUri; }
    public String mirrorPath() { return mirrorPath; }
    public int mirrorTimeoutMs() { return mirrorTimeoutMs; }
    public int rateLimitRps() { return rateLimitRps; }
    public int rateLimitBurst() { return rateLimitBurst; }

    public String id() {
        return definition.getId();
    }

    public boolean pathMatches(String path) {
        return switch (pathType) {
            case EXACT -> exactPath.equals(path);
            case PREFIX -> Paths.hasPrefix(path, prefix);
            case REGEX -> regex.matcher(path).matches();
        };
    }
}
