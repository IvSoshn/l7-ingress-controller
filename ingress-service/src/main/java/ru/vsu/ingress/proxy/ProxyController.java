package ru.vsu.ingress.proxy;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Catch-all L7 entry point. Actuator endpoints are registered with a higher precedence and
 * are therefore not proxied.
 */
@RestController
public class ProxyController {
    private final ProxyService proxyService;

    public ProxyController(ProxyService proxyService) {
        this.proxyService = proxyService;
    }

    @RequestMapping(value = "/**", method = {
            RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH,
            RequestMethod.DELETE, RequestMethod.HEAD, RequestMethod.OPTIONS
    })
    public Mono<ResponseEntity<byte[]>> proxy(ServerWebExchange exchange) {
        return proxyService.handle(exchange);
    }
}
