package ru.vsu.ingress.proxy;

import org.springframework.http.HttpHeaders;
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
        String path = request.getURI().getPath();
        HttpHeaders headers = request.getHeaders(); // Получаем заголовки
        return proxyService.forwardRequest(body, path, headers);
    }
}