package ru.vsu.ingress.ratelimit;

import org.springframework.stereotype.Component;
import ru.vsu.common.routing.CompiledRoute;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * One token bucket per route. The key includes the configured rate, so a configuration
 * reload creates a fresh bucket instead of inheriting stale tokens.
 */
@Component
public class RateLimiterRegistry {
    private final ConcurrentMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    public boolean allow(CompiledRoute route) {
        if (route.rateLimitRps() <= 0) {
            return true;
        }
        String key = route.id() + ":" + route.rateLimitRps() + ":" + route.rateLimitBurst();
        TokenBucket bucket = buckets.computeIfAbsent(key,
                ignored -> new TokenBucket(route.rateLimitRps(), route.rateLimitBurst()));
        return bucket.tryAcquire();
    }
}
