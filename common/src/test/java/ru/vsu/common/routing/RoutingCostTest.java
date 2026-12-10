package ru.vsu.common.routing;

import org.junit.jupiter.api.Test;
import ru.vsu.common.config.BackendConfig;
import ru.vsu.common.config.Defaults;
import ru.vsu.common.config.Match;
import ru.vsu.common.config.PathMatch;
import ru.vsu.common.config.RouteConfig;
import ru.vsu.common.config.RouteDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Indicative (not JMH) comparison of the three lookup strategies. The numbers are printed to
 * the surefire report and used in REPORT.md; they are not asserted, because timing on a
 * shared CI host is noisy.
 */
class RoutingCostTest {
    private static final int WARMUP = 100_000;
    private static final int ITERATIONS = 1_000_000;

    @Test
    void compareLookupStrategies() {
        List<RouteDefinition> definitions = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            int index = i;
            definitions.add(route("prefix-" + index, path -> path.setPrefix("/api/v" + index + "/resource")));
        }
        definitions.add(route("exact", path -> path.setExact("/exact/path")));
        definitions.add(route("regex", path -> path.setRegex("/orders/[0-9]+")));

        RouteConfig config = new RouteConfig();
        config.setDefaults(new Defaults());
        config.setRoutes(definitions);
        RouteMatcher matcher = RouteMatcher.compile(config);

        double exact = measure(matcher, "/exact/path");
        double prefix = measure(matcher, "/api/v99/resource/42");
        double regex = measure(matcher, "/orders/12345");

        System.out.printf("%nRouting lookup cost (ns/op, best of 3): exact=%.1f prefix=%.1f regex=%.1f%n",
                exact, prefix, regex);
    }

    private static double measure(RouteMatcher matcher, String path) {
        RequestInfo request = new RequestInfo("GET", path, Map.of(), Map.of(), Map.of());
        for (int i = 0; i < WARMUP; i++) {
            matcher.match(request);
        }
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            long started = System.nanoTime();
            for (int i = 0; i < ITERATIONS; i++) {
                matcher.match(request);
            }
            double nanos = (System.nanoTime() - started) / (double) ITERATIONS;
            best = Math.min(best, nanos);
        }
        return best;
    }

    private static RouteDefinition route(String id, PathCustomizer customizer) {
        RouteDefinition definition = new RouteDefinition();
        definition.setId(id);
        PathMatch path = new PathMatch();
        customizer.customize(path);
        Match match = new Match();
        match.setPath(path);
        definition.setMatch(match);
        BackendConfig backend = new BackendConfig();
        backend.setUrl("http://localhost:8081");
        definition.setBackend(backend);
        return definition;
    }

    @FunctionalInterface
    private interface PathCustomizer {
        void customize(PathMatch path);
    }
}
