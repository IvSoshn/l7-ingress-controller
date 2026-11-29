package ru.vsu.ingress.proxy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
public class FallbackController {
    private static final Logger log = LoggerFactory.getLogger(FallbackController.class);

    @RequestMapping("/fallback")
    public Mono<String> fallback() {
        log.warn("Fallback triggered! Backend is likely down.");
        return Mono.just("{\"status\": \"Service Unavailable\", \"message\": \"Backend is down, please try again later\"}");
    }
}