package ru.vsu.common.config;

import java.util.ArrayList;
import java.util.List;

/**
 * Root of the declarative routing configuration.
 */
public class RouteConfig {
    private Defaults defaults = new Defaults();
    private List<RouteDefinition> routes = new ArrayList<>();

    public Defaults getDefaults() {
        return defaults;
    }

    public void setDefaults(Defaults defaults) {
        this.defaults = defaults;
    }

    public List<RouteDefinition> getRoutes() {
        return routes;
    }

    public void setRoutes(List<RouteDefinition> routes) {
        this.routes = routes;
    }
}
