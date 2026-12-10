package ru.vsu.stub;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Demo ML service. The production endpoint returns a stable v1 prediction; the shadow
 * endpoint deliberately returns a different v2-beta payload so the ingress can demonstrate
 * both matching and mismatching responses.
 */
@RestController
public class StubController {
    private static final Logger log = LoggerFactory.getLogger(StubController.class);
    private final AtomicLong prodCalls = new AtomicLong();
    private final AtomicLong mirrorCalls = new AtomicLong();

    @Value("${stub.mirror-delay-ms:0}")
    private long mirrorDelayMs;

    @PostMapping(value = "/api/predict", consumes = MediaType.ALL_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> predict(@RequestBody(required = false) String body,
                                       @RequestHeader(value = "X-Ingress-Route", required = false) String route,
                                       @RequestHeader(value = "X-User-Beta", required = false) String beta) {
        long call = prodCalls.incrementAndGet();
        boolean canary = "api-beta".equals(route) || "true".equalsIgnoreCase(beta);
        log.info("prod predict #{} route={} canary={}", call, route, canary);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("model_version", canary ? "v2-beta-canary" : "v1");
        response.put("prediction", "success");
        response.put("probability", canary ? 0.87 : 0.85);
        response.put("route", route == null ? "api-predict" : route);
        response.put("call", call);
        return response;
    }

    @PostMapping(value = "/mirror/predict", consumes = MediaType.ALL_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> mirror(@RequestBody(required = false) String body,
                                      @RequestHeader(value = "X-Request-Id", required = false) String requestId) {
        long call = mirrorCalls.incrementAndGet();
        if (mirrorDelayMs > 0) {
            try {
                Thread.sleep(mirrorDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        log.info("mirror predict #{} requestId={}", call, requestId);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("model_version", "v2-beta");
        response.put("prediction", "success");
        // Deliberately different from v1 so that mismatch analysis has something to find.
        response.put("probability", 0.82);
        response.put("shadow", true);
        response.put("call", call);
        return response;
    }

    @RequestMapping(value = "/api/echo", method = {RequestMethod.GET, RequestMethod.POST,
            RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public Map<String, Object> echo(@RequestBody(required = false) String body,
                                    @RequestHeader Map<String, String> headers,
                                    @RequestParam Map<String, String> query,
                                    jakarta.servlet.http.HttpServletRequest request) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("method", request.getMethod());
        response.put("path", request.getRequestURI());
        response.put("query", query);
        response.put("headers", headers);
        response.put("body", body);
        return response;
    }

    @GetMapping(value = "/api/items/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> item(@PathVariable String id) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", id);
        response.put("name", "item-" + id);
        response.put("available", true);
        return response;
    }

    @RequestMapping(value = "/api/limited", method = {RequestMethod.GET, RequestMethod.POST})
    public Map<String, Object> limited() {
        return Map.of("status", "ok", "endpoint", "/api/limited");
    }

    @GetMapping("/healthz")
    public Map<String, Object> healthz() {
        return Map.of("status", "UP", "service", "stub-service",
                "prodCalls", prodCalls.get(), "mirrorCalls", mirrorCalls.get());
    }

    @GetMapping("/")
    public ResponseEntity<Map<String, Object>> root() {
        return ResponseEntity.ok(Map.of(
                "service", "stub-service",
                "endpoints", java.util.List.of("/api/predict", "/mirror/predict", "/api/echo",
                        "/api/items/{id}", "/api/limited", "/healthz")
        ));
    }
}
