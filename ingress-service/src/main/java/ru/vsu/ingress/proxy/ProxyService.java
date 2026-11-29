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

        // ОДИН РАЗ бросаем кубик
        boolean isMirrored = ThreadLocalRandom.current().nextDouble() <= 0.1; 
        RequestLog requestLog = new RequestLog(path, body, isMirrored);
        
        log.info("Routing {} to {}", path, backendUrl);

        return WebClient.create(backendUrl).post()
                .uri("/api/predict")
                .contentType(MediaType.TEXT_PLAIN)
                .bodyValue(body == null ? "" : body)
                .retrieve()
                .bodyToMono(String.class)
                .flatMap(prodResponse -> {
                    // Сохраняем ответ прода
                    requestLog.setProdResponse(prodResponse);
                    repository.save(requestLog);

                    // Если кубик сказал "да" - отправляем в зеркало
                    if (isMirrored) {
                        mirroringService.mirrorRequest(body, requestLog);
                    }

                    return Mono.just(prodResponse);
                })
                .onErrorResume(e -> {
                    log.error("Error forwarding request to {}: {}", backendUrl, e.getMessage());
                    return WebClient.create("http://localhost:8080")
                            .get()
                            .uri("/fallback")
                            .retrieve()
                            .bodyToMono(String.class)
                            .onErrorResume(fallbackError -> Mono.just("{\"status\": \"Fallback Error\"}"));
                });
    }
}