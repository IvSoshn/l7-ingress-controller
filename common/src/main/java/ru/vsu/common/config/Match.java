package ru.vsu.common.config;

import java.util.Map;

/**
 * Content-based match conditions. All non-null sections must match (AND).
 */
public class Match {
    private PathMatch path;
    private Map<String, String> headers;
    private Map<String, String> query;
    private Map<String, String> cookies;

    public PathMatch getPath() {
        return path;
    }

    public void setPath(PathMatch path) {
        this.path = path;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, String> headers) {
        this.headers = headers;
    }

    public Map<String, String> getQuery() {
        return query;
    }

    public void setQuery(Map<String, String> query) {
        this.query = query;
    }

    public Map<String, String> getCookies() {
        return cookies;
    }

    public void setCookies(Map<String, String> cookies) {
        this.cookies = cookies;
    }
}
