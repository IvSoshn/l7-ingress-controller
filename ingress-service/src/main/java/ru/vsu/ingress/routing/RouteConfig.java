package ru.vsu.ingress.routing;

import java.util.List;
import java.util.Map;

public class RouteConfig {
    private List<Route> routes;

    public List<Route> getRoutes() { return routes; }
    public void setRoutes(List<Route> routes) { this.routes = routes; }

    public static class Route {
        private String id;
        private PathMatch path;
        private String backend;
        private Map<String, String> headers;

        public Map<String, String> getHeaders() { return headers; }
        public void setHeaders(Map<String, String> headers) { this.headers = headers; }
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public PathMatch getPath() { return path; }
        public void setPath(PathMatch path) { this.path = path; }
        public String getBackend() { return backend; }
        public void setBackend(String backend) { this.backend = backend; }
    }

    public static class PathMatch {
        private String prefix;
        private String exact;

        public String getPrefix() { return prefix; }
        public void setPrefix(String prefix) { this.prefix = prefix; }
        public String getExact() { return exact; }
        public void setExact(String exact) { this.exact = exact; }
    }
}