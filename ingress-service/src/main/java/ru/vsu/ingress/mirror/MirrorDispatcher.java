package ru.vsu.ingress.mirror;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import ru.vsu.common.routing.CompiledRoute;
import ru.vsu.ingress.config.IngressMetrics;
import ru.vsu.ingress.config.IngressProperties;
import ru.vsu.ingress.persistence.RequestLogWriter;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded, fully decoupled shadow-traffic dispatcher.
 *
 * <p>Guarantees:</p>
 * <ul>
 *   <li>{@link #submit(MirrorTask)} only performs a sampling decision and a non-blocking queue
 *       offer; it never waits for the mirror backend and never touches the client response.</li>
 *   <li>Mirror work runs on a dedicated fixed-size pool. The main Netty event loop is not used.</li>
 *   <li>Each mirror call has its own timeout. A slow or dead mirror backend can only fill the
 *       bounded queue; overflow is dropped and counted, never propagated to the caller.</li>
 *   <li>The guarantee is at-most-once: a dropped shadow request is not retried.</li>
 * </ul>
 */
@Component
public class MirrorDispatcher {
    private static final Logger log = LoggerFactory.getLogger(MirrorDispatcher.class);
    private static final Set<String> HOP_BY_HOP = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade", "host", "content-length",
            "expect", "http2-settings"
    );
    private static final byte[] EMPTY = new byte[0];

    private final WebClient webClient;
    private final IngressProperties properties;
    private final IngressMetrics metrics;
    private final RequestLogWriter writer;
    private final ResponseComparator comparator;
    private final ThreadPoolExecutor executor;
    private final AtomicInteger inflight = new AtomicInteger();

    public MirrorDispatcher(WebClient webClient,
                            IngressProperties properties,
                            IngressMetrics metrics,
                            RequestLogWriter writer,
                            ResponseComparator comparator) {
        this.webClient = webClient;
        this.properties = properties;
        this.metrics = metrics;
        this.writer = writer;
        this.comparator = comparator;
        int workers = Math.max(1, properties.getMirror().getWorkers());
        int capacity = Math.max(1, properties.getMirror().getQueueCapacity());
        this.executor = new ThreadPoolExecutor(
                workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(capacity),
                runnable -> {
                    Thread thread = new Thread(runnable, "mirror-worker");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    /**
     * Sampling decision, made exactly once per request so the database flag and the
     * dispatched task cannot disagree.
     */
    public boolean shouldMirror(CompiledRoute route) {
        if (!route.mirrorEnabled() || route.mirrorRatio() <= 0.0) {
            return false;
        }
        if (ThreadLocalRandom.current().nextDouble() >= route.mirrorRatio()) {
            metrics.mirrorSkipped();
            return false;
        }
        return true;
    }

    /**
     * Non-blocking submission. Returns immediately in every case.
     */
    public void submit(MirrorTask task, boolean sampled) {
        if (!sampled) {
            return;
        }
        try {
            executor.execute(() -> mirror(task));
            metrics.mirrorAccepted(task.route().id());
            metrics.mirrorQueueDepth(executor.getQueue().size());
        } catch (RejectedExecutionException e) {
            metrics.mirrorDropped("queue_full");
            metrics.mirrorQueueDepth(executor.getQueue().size());
            log.debug("Mirror queue full; dropped shadow request {}", task.requestId());
        }
    }

    private void mirror(MirrorTask task) {
        int current = inflight.incrementAndGet();
        metrics.mirrorInflight(current);
        metrics.mirrorQueueDepth(executor.getQueue().size());
        long started = System.nanoTime();
        try {
            URI uri = targetUri(task);
            WebClient.RequestBodySpec spec = webClient.method(HttpMethod.valueOf(task.method()))
                    .uri(uri)
                    .headers(headers -> {
                        copyEndToEndHeaders(task.headers(), headers);
                        headers.set("X-Mirror", "true");
                        headers.set("X-Request-Id", task.requestId());
                    });
            if (task.body().length > 0) {
                spec.bodyValue(task.body());
            }

            MirrorResponse response = spec.exchangeToMono(clientResponse ->
                            clientResponse.bodyToMono(byte[].class)
                                    .defaultIfEmpty(EMPTY)
                                    .map(body -> MirrorResponse.of(clientResponse.statusCode(), body)))
                    .timeout(Duration.ofMillis(task.route().mirrorTimeoutMs()))
                    .block();

            if (response == null) {
                throw new IllegalStateException("empty mirror response");
            }
            long duration = System.nanoTime() - started;
            String mirrorBody = new String(response.body(), StandardCharsets.UTF_8);
            if (response.status() >= 500) {
                metrics.mirrorDropped("mirror_5xx");
                writer.updateMirror(task.requestId(), response.status(), mirrorBody, null,
                        "mirror status " + response.status());
                return;
            }
            boolean match = comparator.matches(task.prodStatus(), response.status(),
                    task.prodBody(), mirrorBody);
            writer.updateMirror(task.requestId(), response.status(), mirrorBody, match, null);
            metrics.mirrorCompleted(task.route().id(), response.status(), duration,
                    response.body().length, !match);
        } catch (Exception e) {
            if (isTimeout(e)) {
                metrics.mirrorDropped("timeout");
                writer.updateMirror(task.requestId(), null, null, null, "timeout");
                log.debug("Mirror timeout for request {}", task.requestId());
                return;
            }
            metrics.mirrorDropped("error");
            writer.updateMirror(task.requestId(), null, null, null, truncate(e.getMessage(), 500));
            log.debug("Mirror failed for request {}: {}", task.requestId(), e.getMessage());
        } finally {
            metrics.mirrorInflight(inflight.decrementAndGet());
            metrics.mirrorQueueDepth(executor.getQueue().size());
        }
    }

    private URI targetUri(MirrorTask task) {
        CompiledRoute route = task.route();
        String path = route.mirrorPath() != null ? route.mirrorPath() : task.path();
        UriComponentsBuilder builder = UriComponentsBuilder.fromUri(route.mirrorUri());
        String basePath = route.mirrorUri().getRawPath();
        if (basePath != null && !basePath.isBlank() && !"/".equals(basePath)) {
            path = trimTrailingSlash(basePath) + (path.startsWith("/") ? path : "/" + path);
        }
        builder.replacePath(path);
        builder.replaceQuery(task.rawQuery());
        return builder.build(true).toUri();
    }

    private static String trimTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private void copyEndToEndHeaders(Map<String, List<String>> source,
                                     org.springframework.http.HttpHeaders target) {
        for (Map.Entry<String, List<String>> header : source.entrySet()) {
            String name = header.getKey();
            if (name == null || HOP_BY_HOP.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            target.put(name, header.getValue());
        }
    }

    private static boolean isTimeout(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof TimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }

    public int queueSize() {
        return executor.getQueue().size();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
