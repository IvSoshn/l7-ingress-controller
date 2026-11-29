package ru.vsu.ingress.proxy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import ru.vsu.ingress.mirror.MirroringService;
import ru.vsu.ingress.config.MetricsConfig;
import ru.vsu.ingress.persistence.RequestLog;
import ru.vsu.ingress.persistence.RequestLogRepository;
import ru.vsu.ingress.routing.RouteService;

import java.util.concurrent.ThreadLocalRandom;

@Service
public class ProxyService {
    private static final Logger log = LoggerFactory.getLogger(ProxyService.class);

    private final MirroringService mirroringService;
    private final MetricsConfig metrics;
    private final RequestLogRepository repository;
    private final RouteService routeService;

    public ProxyService(MirroringService mirroringService, MetricsConfig metrics, RequestLogRepository repository, RouteService routeService) {
        this.mirroringService = mirroringService;
        this.metrics = metrics;
        this.repository = repository;
        this.routeService = routeService;
    }

    public Mono<String> forwardRequest(String body, String path, HttpHeaders headers) {
        metrics.totalRequests.increment();
        
        String backendUrl = routeService.resolveBackend(path, headers);
        if (backendUrl == null) {
            log.warn("No route found for path: {} and headers: {}", path, headers);
            return Mono.just("404 Not Found: No route configured");
        }

        boolean isMirrored = ThreadLocalRandom.current().nextDouble() <= 0.1; 
        try {
            repository.save(new RequestLog(path, body, isMirrored));
        } catch (Exception e) {
            log.error("Failed to save log to DB", e);
        }

        log.info("Routing {} to {}", path, backendUrl);

        if (isMirrored) {
            mirroringService.mirrorRequest(body);
        }

        return WebClient.create(backendUrl).post()
                .uri("/api/echo")
                .contentType(MediaType.TEXT_PLAIN)
                .bodyValue(body == null ? "" : body)
                .retrieve()
                .bodyToMono(String.class)
                .onErrorResume(e -> {
                    log.error("Error forwarding request to {}: {}", backendUrl, e.getMessage());
                    // Вызываем Fallback
                    return WebClient.create("http://localhost:8080")
                            .get()
                            .uri("/fallback")
                            .retrieve()
                            .bodyToMono(String.class)
                            .onErrorResume(fallbackError -> Mono.just("{\"status\": \"Fallback Error\"}"));
                });
    }
}