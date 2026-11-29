package ru.vsu.ingress.mirror;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import ru.vsu.ingress.config.MetricsConfig;

import java.util.concurrent.ThreadLocalRandom;

@Service
public class MirroringService {
    private static final Logger log = LoggerFactory.getLogger(MirroringService.class);

    private final WebClient mirrorClient = WebClient.create("http://localhost:8081");
    private final MirrorProperties properties;
    private final MetricsConfig metrics;

    public MirroringService(MirrorProperties properties, MetricsConfig metrics) {
        this.properties = properties;
        this.metrics = metrics;
    }

    @Async
    public void mirrorRequest(String body) {
        if (ThreadLocalRandom.current().nextDouble() > properties.getRatio()) {
            return;
        }

        metrics.mirroredRequests.increment(); // Считаем отправленные в зеркало
        log.info("Mirroring request (ratio: {})...", properties.getRatio());
        
        mirrorClient.post()
                .uri("/mirror")
                .header("Content-Type", "text/plain")
                .bodyValue(body == null ? "" : body)
                .retrieve()
                .bodyToMono(String.class)
                .subscribe(
                    response -> log.info("Mirror success."),
                    error -> {
                        log.warn("Mirror failed: {}", error.getMessage());
                        metrics.mirrorDropped.increment(); // Считаем упавшие
                    }
                );
    }
}