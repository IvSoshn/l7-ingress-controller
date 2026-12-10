package ru.vsu.ingress.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Central metric facade. Metric names intentionally use dots; Micrometer converts them to
 * Prometheus snake_case and appends {@code _total} to counters.
 *
 * <ul>
 *   <li>{@code ingress_requests_total{route,method,status}}</li>
 *   <li>{@code ingress_request_duration_seconds{route,method,status}} (histogram, p50/p95/p99)</li>
 *   <li>{@code ingress_errors_total{route,reason}}</li>
 *   <li>{@code ingress_mirror_requests_total{route}} — requests accepted for shadowing</li>
 *   <li>{@code ingress_mirror_completed_total{route,status}}</li>
 *   <li>{@code ingress_mirror_dropped_total{reason}}</li>
 *   <li>{@code ingress_mirror_mismatch_total{route}}</li>
 *   <li>{@code ingress_mirror_bytes_total{route}}</li>
 *   <li>{@code ingress_mirror_queue_size}, {@code ingress_mirror_inflight}</li>
 * </ul>
 */
@Component
public class IngressMetrics {
    private final MeterRegistry registry;
    private final AtomicInteger mirrorQueueDepth = new AtomicInteger();
    private final AtomicInteger mirrorInflight = new AtomicInteger();
    private final AtomicInteger persistenceQueueDepth = new AtomicInteger();

    private final Counter configReloadOk;
    private final Counter configReloadFailed;
    private final Counter mirrorSkipped;
    private final Counter persistenceDropped;

    public IngressMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.configReloadOk = Counter.builder("ingress.config.reload")
                .tag("result", "success")
                .description("Successful route configuration reloads")
                .register(registry);
        this.configReloadFailed = Counter.builder("ingress.config.reload")
                .tag("result", "failure")
                .description("Failed route configuration reloads")
                .register(registry);
        this.mirrorSkipped = Counter.builder("ingress.mirror.skipped")
                .description("Requests not mirrored because of sampling")
                .register(registry);
        this.persistenceDropped = Counter.builder("ingress.persistence.dropped")
                .description("Request log records dropped because the writer queue was full")
                .register(registry);

        Gauge.builder("ingress.mirror.queue.size", mirrorQueueDepth, AtomicInteger::get)
                .description("Pending mirror tasks")
                .register(registry);
        Gauge.builder("ingress.mirror.inflight", mirrorInflight, AtomicInteger::get)
                .description("Mirror requests currently in flight")
                .register(registry);
        Gauge.builder("ingress.persistence.queue.size", persistenceQueueDepth, AtomicInteger::get)
                .description("Pending request-log writes")
                .register(registry);
    }

    public void request(String routeId, String method, int status, long durationNanos) {
        String route = safe(routeId);
        String httpMethod = safe(method);
        String statusValue = Integer.toString(status);
        Counter.builder("ingress.requests")
                .tags("route", route, "method", httpMethod, "status", statusValue)
                .register(registry)
                .increment();
        Timer.builder("ingress.request.duration")
                .tags("route", route, "method", httpMethod, "status", statusValue)
                .publishPercentileHistogram()
                .register(registry)
                .record(Duration.ofNanos(Math.max(0, durationNanos)));
    }

    public void error(String routeId, String reason) {
        Counter.builder("ingress.errors")
                .tags("route", safe(routeId), "reason", safe(reason))
                .register(registry)
                .increment();
    }

    public void rateLimited(String routeId) {
        Counter.builder("ingress.rate_limited")
                .tag("route", safe(routeId))
                .register(registry)
                .increment();
    }

    public void circuitOpen(String routeId) {
        Counter.builder("ingress.circuit_open")
                .tag("route", safe(routeId))
                .register(registry)
                .increment();
    }

    public void mirrorAccepted(String routeId) {
        Counter.builder("ingress.mirror.requests")
                .tag("route", safe(routeId))
                .register(registry)
                .increment();
    }

    public void mirrorSkipped() {
        mirrorSkipped.increment();
    }

    public void mirrorDropped(String reason) {
        Counter.builder("ingress.mirror.dropped")
                .tag("reason", safe(reason))
                .register(registry)
                .increment();
    }

    public void mirrorCompleted(String routeId, int status, long durationNanos, int bytes, boolean mismatch) {
        Counter.builder("ingress.mirror.completed")
                .tags("route", safe(routeId), "status", Integer.toString(status))
                .register(registry)
                .increment();
        if (bytes > 0) {
            Counter.builder("ingress.mirror.bytes")
                    .tag("route", safe(routeId))
                    .register(registry)
                    .increment(bytes);
        }
        if (mismatch) {
            Counter.builder("ingress.mirror.mismatch")
                    .tag("route", safe(routeId))
                    .register(registry)
                    .increment();
        }
        Timer.builder("ingress.mirror.duration")
                .tag("route", safe(routeId))
                .publishPercentileHistogram()
                .register(registry)
                .record(Duration.ofNanos(Math.max(0, durationNanos)));
    }

    public void configReloadSuccess(int routes) {
        configReloadOk.increment();
    }

    public void configReloadFailed() {
        configReloadFailed.increment();
    }

    public void persistenceDropped() {
        persistenceDropped.increment();
    }

    public void mirrorQueueDepth(int value) {
        mirrorQueueDepth.set(value);
    }

    public void mirrorInflight(int value) {
        mirrorInflight.set(value);
    }

    public void persistenceQueueDepth(int value) {
        persistenceQueueDepth.set(value);
    }

    private static String safe(String value) {
        return value == null ? "unknown" : value;
    }
}
