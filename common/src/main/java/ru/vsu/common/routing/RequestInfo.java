package ru.vsu.common.routing;

import java.util.List;
import java.util.Map;

/**
 * Immutable view of an incoming request used by the matching engine.
 * Header names are matched case-insensitively; query and cookie names are case-sensitive.
 */
public record RequestInfo(
        String method,
        String path,
        Map<String, List<String>> headers,
        Map<String, List<String>> query,
        Map<String, String> cookies
) {
    public RequestInfo {
        method = method == null ? "GET" : method.toUpperCase();
        path = path == null || path.isEmpty() ? "/" : path;
        headers = headers == null ? Map.of() : headers;
        query = query == null ? Map.of() : query;
        cookies = cookies == null ? Map.of() : cookies;
    }
}
