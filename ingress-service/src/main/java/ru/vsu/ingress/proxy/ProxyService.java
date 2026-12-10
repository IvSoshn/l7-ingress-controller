package ru.vsu.ingress.proxy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import ru.vsu.common.routing.CompiledRoute;
import ru.vsu.common.routing.Paths;
import ru.vsu.common.routing.RequestInfo;
import ru.vsu.common.routing.RouteMatch;
import ru.vsu.ingress.circuit.CircuitBreakerRegistry;
import ru.vsu.ingress.config.IngressMetrics;
import ru.vsu.ingress.config.IngressProperties;
import ru.vsu.ingress.config.RouteConfigLoader;
import ru.vsu.ingress.mirror.MirrorDispatcher;
import ru.vsu.ingress.mirror.MirrorTask;
import ru.vsu.ingress.persistence.RequestLog;
import ru.vsu.ingress.persistence.RequestLogWriter;
import ru.vsu.ingress.ratelimit.RateLimiterRegistry;

import java.net.ConnectException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

/**
 * Request lifecycle:
 * <ol>
 *   <li>match the route (exact/prefix trie/regex + header/query/cookie/method filters);</li>
 *   <li>apply rate limiting and the backend circuit breaker;</li>
 *   <li>read the body with a hard size limit;</li>
 *   <li>forward method, path, query, headers and body through a pooled WebClient with a timeout;</li>
 *   <li>return the upstream status and body unchanged;</li>
 *   <li>enqueue an asynchronous log write and, if sampled, a bounded shadow request.</li>
 * </ol>
 * No blocking database or mirror call is executed on the Netty event loop.
 */
@Service
public class ProxyService {
    private static final Logger log = LoggerFactory.getLogger(ProxyService.class);
    private static final Set<String> HOP_BY_HOP = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade", "host", "content-length",
            "expect", "http2-settings"
    );
    private static final byte[] EMPTY = new byte[0];
    private static final int LOG_BODY_LIMIT = 65_536;

    private final RouteConfigLoader routeConfigLoader;
    private final RateLimiterRegistry rateLimiter;
    private final CircuitBreakerRegistry circuitBreaker;
    private final MirrorDispatcher mirrorDispatcher;
    private final RequestLogWriter requestLogWriter;
    private final IngressMetrics metrics;
    private final IngressProperties properties;
    private final WebClient webClient;
    private final ObjectMapper objectMapper;

    public ProxyService(RouteConfigLoader routeConfigLoader,
                        RateLimiterRegistry rateLimiter,
                        CircuitBreakerRegistry circuitBreaker,
                        MirrorDispatcher mirrorDispatcher,
                        RequestLogWriter requestLogWriter,
                        IngressMetrics metrics,
                        IngressProperties properties,
                        WebClient webClient,
                        ObjectMapper objectMapper) {
        this.routeConfigLoader = routeConfigLoader;
        this.rateLimiter = rateLimiter;
        this.circuitBreaker = circuitBreaker;
        this.mirrorDispatcher = mirrorDispatcher;
        this.requestLogWriter = requestLogWriter;
        this.metrics = metrics;
        this.properties = properties;
        this.webClient = webClient;
        this.objectMapper = objectMapper;
    }

    public Mono<ResponseEntity<byte[]>> handle(ServerWebExchange exchange) {
        long started = System.nanoTime();
        ServerHttpRequest request = exchange.getRequest();
        String method = request.getMethod().name();
        String path = request.getPath().value();
        String rawPath = request.getURI().getRawPath();
        String rawQuery = request.getURI().getRawQuery();
        Map<String, List<String>> headers = copyHeaders(request.getHeaders());
        Map<String, List<String>> query = copyQuery(request.getQueryParams());
        Map<String, String> cookies = copyCookies(request);

        RequestInfo info = new RequestInfo(method, path, headers, query, cookies);
        Optional<RouteMatch> match = routeConfigLoader.matcher().match(info);
        if (match.isEmpty()) {
            metrics.request("none", method, 404, System.nanoTime() - started);
            return Mono.just(errorResponse(404, "no route configured", newRequestId()));
        }

        CompiledRoute route = match.get().route();
        if (!rateLimiter.allow(route)) {
            metrics.rateLimited(route.id());
            metrics.request(route.id(), method, 429, System.nanoTime() - started);
            return Mono.just(errorResponse(429, "rate limit exceeded", newRequestId()));
        }
        if (!circuitBreaker.allow(route)) {
            metrics.circuitOpen(route.id());
            metrics.request(route.id(), method, 503, System.nanoTime() - started);
            return Mono.just(errorResponse(503, "circuit breaker open for backend", newRequestId()));
        }

        String requestId = newRequestId();
        boolean sampled = mirrorDispatcher.shouldMirror(route);

        return readBody(request)
                .flatMap(body -> {
                    long durationNanos = System.nanoTime() - started;
                    if (body.length > properties.getMaxBodyBytes()) {
                        metrics.request(route.id(), method, 413, durationNanos);
                        return Mono.just(errorResponse(413, "request body too large", requestId));
                    }
                    RequestLog requestLog = new RequestLog(
                            requestId, route.id(), method, path, rawQuery,
                            truncate(new String(body, StandardCharsets.UTF_8), LOG_BODY_LIMIT),
                            Instant.now());
                    requestLog.setMirrored(sampled);

                    return forward(route, request, rawPath, rawQuery, headers, body, requestId)
                            .flatMap(response -> {
                                int status = response.getStatusCode().value();
                                String prodBody = new String(bodyOf(response), StandardCharsets.UTF_8);
                                long elapsed = System.nanoTime() - started;
                                requestLog.setProdStatus(status);
                                requestLog.setProdResponse(truncate(prodBody, LOG_BODY_LIMIT));
                                requestLog.setDurationMs(elapsed / 1_000_000);
                                requestLogWriter.persist(requestLog);

                                if (sampled) {
                                    MirrorTask task = new MirrorTask(
                                            requestId, route, method, path, rawQuery, headers, body,
                                            status, prodBody, System.nanoTime());
                                    mirrorDispatcher.submit(task, true);
                                }
                                circuitBreaker.recordSuccess(route);
                                metrics.request(route.id(), method, status, elapsed);
                                return Mono.just(response);
                            })
                            .onErrorResume(error -> {
                                long elapsed = System.nanoTime() - started;
                                circuitBreaker.recordFailure(route);
                                metrics.error(route.id(), classify(error));
                                metrics.request(route.id(), method, 503, elapsed);
                                requestLog.setProdStatus(503);
                                requestLog.setProdResponse("{\"error\":\"backend unavailable\"}");
                                requestLog.setDurationMs(elapsed / 1_000_000);
                                requestLogWriter.persist(requestLog);
                                log.warn("Backend {} failed for route {}: {}",
                                        route.backendUri(), route.id(), error.toString());
                                return Mono.just(errorResponse(503, "backend unavailable", requestId));
                            });
                })
                .onErrorResume(DataBufferLimitException.class, error -> {
                    metrics.request(route.id(), method, 413, System.nanoTime() - started);
                    return Mono.just(errorResponse(413, "request body too large", requestId));
                })
                .onErrorResume(PayloadTooLargeException.class, error -> {
                    metrics.request(route.id(), method, 413, System.nanoTime() - started);
                    return Mono.just(errorResponse(413, "request body too large", requestId));
                });
    }

    private Mono<ResponseEntity<byte[]>> forward(CompiledRoute route,
                                                 ServerHttpRequest request,
                                                 String rawPath,
                                                 String rawQuery,
                                                 Map<String, List<String>> headers,
                                                 byte[] body,
                                                 String requestId) {
        URI target = targetUri(route, rawPath, rawQuery);
        String method = request.getMethod().name();
        HttpHeaders outgoing = outgoingHeaders(request, headers, requestId);

        WebClient.RequestBodySpec spec = webClient.method(HttpMethod.valueOf(method))
                .uri(target)
                .headers(httpHeaders -> httpHeaders.addAll(outgoing));
        if (body.length > 0 && !"HEAD".equalsIgnoreCase(method)) {
            spec.bodyValue(body);
        }

        return spec.exchangeToMono(response -> response.bodyToMono(byte[].class)
                        .defaultIfEmpty(EMPTY)
                        .map(bytes -> {
                            HttpHeaders responseHeaders = new HttpHeaders();
                            response.headers().asHttpHeaders().forEach((name, values) -> {
                                if (name != null && !HOP_BY_HOP.contains(name.toLowerCase(Locale.ROOT))
                                        && !"content-length".equalsIgnoreCase(name)) {
                                    responseHeaders.put(name, new ArrayList<>(values));
                                }
                            });
                            responseHeaders.set("X-Request-Id", requestId);
                            return ResponseEntity.status(response.statusCode())
                                    .headers(responseHeaders)
                                    .body(bytes);
                        }))
                .timeout(Duration.ofMillis(route.backendTimeoutMs()));
    }

    private Mono<byte[]> readBody(ServerHttpRequest request) {
        return DataBufferUtils.join(request.getBody(), properties.getMaxBodyBytes())
                .map(buffer -> {
                    try {
                        byte[] bytes = new byte[buffer.readableByteCount()];
                        buffer.read(bytes);
                        return bytes;
                    } finally {
                        DataBufferUtils.release(buffer);
                    }
                })
                .defaultIfEmpty(EMPTY);
    }

    private URI targetUri(CompiledRoute route, String rawPath, String rawQuery) {
        String path = rawPath == null || rawPath.isEmpty() ? "/" : rawPath;
        if (route.stripPrefix() != null && !route.stripPrefix().isBlank()) {
            path = Paths.withoutPrefix(path, route.stripPrefix());
        }
        String basePath = route.backendUri().getRawPath();
        if (basePath != null && !basePath.isBlank() && !"/".equals(basePath)) {
            String base = basePath.endsWith("/") ? basePath.substring(0, basePath.length() - 1) : basePath;
            path = base + (path.startsWith("/") ? path : "/" + path);
        }
        return UriComponentsBuilder.fromUri(route.backendUri())
                .replacePath(path)
                .replaceQuery(rawQuery)
                .build(true)
                .toUri();
    }

    private HttpHeaders outgoingHeaders(ServerHttpRequest request, Map<String, List<String>> headers,
                                        String requestId) {
        HttpHeaders outgoing = new HttpHeaders();
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            String name = header.getKey();
            if (name == null || HOP_BY_HOP.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            outgoing.put(name, new ArrayList<>(header.getValue()));
        }
        String remote = request.getRemoteAddress() == null
                ? "unknown" : request.getRemoteAddress().getAddress().getHostAddress();
        String forwardedFor = outgoing.getFirst("X-Forwarded-For");
        outgoing.set("X-Forwarded-For", forwardedFor == null ? remote : forwardedFor + ", " + remote);
        outgoing.set("X-Forwarded-Proto", request.getSslInfo() == null ? "http" : "https");
        String host = request.getHeaders().getFirst(HttpHeaders.HOST);
        if (host != null) {
            outgoing.set("X-Forwarded-Host", host);
        }
        outgoing.set("X-Request-Id", requestId);
        return outgoing;
    }

    private ResponseEntity<byte[]> errorResponse(int status, String message, String requestId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", status);
        payload.put("error", status == 429 ? "Too Many Requests" : status == 404 ? "Not Found"
                : status == 413 ? "Payload Too Large" : "Service Unavailable");
        payload.put("message", message);
        payload.put("requestId", requestId);
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(payload);
        } catch (Exception e) {
            body = ("{\"status\":" + status + ",\"message\":\"" + message + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Request-Id", requestId);
        if (status == 429 || status == 503) {
            headers.set("Retry-After", "1");
        }
        return ResponseEntity.status(status).headers(headers).body(body);
    }

    private static Map<String, List<String>> copyHeaders(HttpHeaders headers) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        headers.forEach((name, values) -> result.put(name, List.copyOf(values)));
        return result;
    }

    private static Map<String, List<String>> copyQuery(org.springframework.util.MultiValueMap<String, String> query) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        query.forEach((name, values) -> result.put(name, List.copyOf(values)));
        return result;
    }

    private static Map<String, String> copyCookies(ServerHttpRequest request) {
        Map<String, String> result = new LinkedHashMap<>();
        request.getCookies().forEach((name, values) -> {
            if (values != null && !values.isEmpty()) {
                result.put(name, values.get(0).getValue());
            }
        });
        return result;
    }

    private static byte[] bodyOf(ResponseEntity<byte[]> response) {
        return response.getBody() == null ? EMPTY : response.getBody();
    }

    private static String classify(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof TimeoutException) {
                return "timeout";
            }
            if (current instanceof ConnectException) {
                return "connect";
            }
            current = current.getCause();
        }
        return "backend_error";
    }

    private static String newRequestId() {
        return UUID.randomUUID().toString();
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }
}
