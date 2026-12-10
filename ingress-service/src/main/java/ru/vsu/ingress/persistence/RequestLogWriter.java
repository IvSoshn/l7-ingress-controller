package ru.vsu.ingress.persistence;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import ru.vsu.ingress.config.IngressMetrics;
import ru.vsu.ingress.config.IngressProperties;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single-writer queue that keeps blocking JDBC calls off the Netty event loop. If the queue
 * is full, the record is dropped and counted; the proxied request is never blocked or failed
 * because of logging.
 */
@Component
public class RequestLogWriter {
    private static final Logger log = LoggerFactory.getLogger(RequestLogWriter.class);
    private static final long SHUTDOWN_TIMEOUT_MS = 5_000;

    private final RequestLogRepository repository;
    private final IngressProperties properties;
    private final IngressMetrics metrics;
    private final BlockingQueue<Runnable> queue;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private Thread writer;

    public RequestLogWriter(RequestLogRepository repository,
                            IngressProperties properties,
                            IngressMetrics metrics) {
        this.repository = repository;
        this.properties = properties;
        this.metrics = metrics;
        this.queue = new ArrayBlockingQueue<>(Math.max(100, properties.getPersistenceQueueCapacity()));
    }

    @PostConstruct
    void start() {
        if (!properties.isPersistenceEnabled()) {
            log.info("Request log persistence is disabled");
            return;
        }
        writer = new Thread(this::drainLoop, "request-log-writer");
        writer.setDaemon(true);
        writer.start();
    }

    public void persist(RequestLog requestLog) {
        enqueue(() -> repository.save(requestLog));
    }

    public void updateMirror(String id, Integer status, String response, Boolean match, String error) {
        enqueue(() -> repository.updateMirrorResult(id, status, truncate(response, 65_536), match, truncate(error, 500)));
    }

    private void enqueue(Runnable task) {
        if (!properties.isPersistenceEnabled() || !running.get()) {
            return;
        }
        metrics.persistenceQueueDepth(queue.size());
        if (!queue.offer(task)) {
            metrics.persistenceDropped();
        }
    }

    private void drainLoop() {
        while (running.get() || !queue.isEmpty()) {
            try {
                Runnable task = queue.poll(200, TimeUnit.MILLISECONDS);
                if (task != null) {
                    try {
                        task.run();
                    } catch (RuntimeException e) {
                        log.warn("Failed to persist request log: {}", e.getMessage());
                    }
                }
                metrics.persistenceQueueDepth(queue.size());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @PreDestroy
    void stop() {
        running.set(false);
        if (writer != null) {
            try {
                writer.join(SHUTDOWN_TIMEOUT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }
}
