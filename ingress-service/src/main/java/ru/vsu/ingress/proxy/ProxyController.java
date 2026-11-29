package ru.vsu.ingress.proxy;

import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
public class ProxyController {

    private final ProxyService proxyService;

    public ProxyController(ProxyService proxyService) {
        this.proxyService = proxyService;
    }

    @RequestMapping(value = "/api/**", method = {RequestMethod.GET, RequestMethod.POST})
    public Mono<String> proxy(@RequestBody(required = false) String body, ServerHttpRequest request) {
        // Получаем путь из ServerHttpRequest (это WebFlux-стиль)
        String path = request.getURI().getPath();
        return proxyService.forwardRequest(body, path);
    }
}