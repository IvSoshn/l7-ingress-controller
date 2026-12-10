package ru.vsu.ingress.circuit;

import org.springframework.stereotype.Component;
import ru.vsu.common.routing.CompiledRoute;
import ru.vsu.ingress.config.IngressProperties;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Circuit breakers are keyed by backend origin, so all routes that share a backend share
 * its failure state.
 */
@Component
public class CircuitBreakerRegistry {
    private final IngressProperties properties;
    private final ConcurrentMap<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();

    public CircuitBreakerRegistry(IngressProperties properties) {
        this.properties = properties;
    }

    public boolean allow(CompiledRoute route) {
        return breaker(route).allow();
    }

    public void recordSuccess(CompiledRoute route) {
        breaker(route).recordSuccess();
    }

    public void recordFailure(CompiledRoute route) {
        breaker(route).recordFailure();
    }

    public String state(CompiledRoute route) {
        return breaker(route).state();
    }

    private CircuitBreaker breaker(CompiledRoute route) {
        String origin = route.backendUri().getScheme() + "://" + route.backendUri().getAuthority();
        return breakers.computeIfAbsent(origin, ignored -> new CircuitBreaker(
                properties.getCircuitBreaker().getFailureThreshold(),
                properties.getCircuitBreaker().getOpenMs()));
    }
}
