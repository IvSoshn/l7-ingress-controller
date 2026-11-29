package ru.vsu.ingress.mirror;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import ru.vsu.ingress.config.MetricsConfig;
import ru.vsu.ingress.persistence.RequestLog;
import ru.vsu.ingress.persistence.RequestLogRepository;

import java.util.concurrent.CompletableFuture;

@Service
public class MirroringService {
    private static final Logger log = LoggerFactory.getLogger(MirroringService.class);

    private final WebClient mirrorClient = WebClient.create("http://localhost:8081");
    private final MetricsConfig metrics;
    private final RequestLogRepository repository;

    public MirroringService(MetricsConfig metrics, RequestLogRepository repository) {
        this.metrics = metrics;
        this.repository = repository;
    }

    @Async
    public CompletableFuture<String> mirrorRequest(String body, RequestLog originalLog) {
        metrics.mirroredRequests.increment();
        log.info("MIRRORING ML request ID: {}...", originalLog.getId());

        return mirrorClient.post()
                .uri("/mirror/predict") // <-- Изменили путь для ML
                .header("Content-Type", "application/json") // <-- Указали JSON
                .bodyValue(body == null ? "" : body)
                .retrieve()
                .bodyToMono(String.class)
                .map(response -> {
                    String prodResp = originalLog.getProdResponse();
                    boolean match = response.equals(prodResp);
                    
                    log.info("Mirror ID: {}. MATCH: {} (Prod: '{}', Test: '{}')", 
                             originalLog.getId(), match, prodResp, response);
                    
                    repository.updateIsMatch(originalLog.getId(), match);
                    return response;
                })
                .onErrorResume(error -> {
                    log.warn("Mirror FAILED for ID {}: {}", originalLog.getId(), error.getMessage());
                    metrics.mirrorDropped.increment();
                    repository.updateIsMatch(originalLog.getId(), false);
                    return reactor.core.publisher.Mono.empty();
                })
                .toFuture();
    }
}