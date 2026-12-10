package ru.vsu.ingress;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import ru.vsu.ingress.persistence.RequestLog;
import ru.vsu.ingress.persistence.RequestLogRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:ingress;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "ingress.reload-interval-ms=100",
        "ingress.mirror.ratio=1.0",
        "ingress.mirror.workers=2",
        "ingress.mirror.queue-capacity=100",
        "ingress.mirror.timeout-ms=800",
        "ingress.max-body-bytes=2048",
        "ingress.persistence-enabled=true",
        "logging.level.ru.vsu=WARN"
})
class IngressIntegrationTest {
    private static final MockWebServer UPSTREAM = startUpstream();
    private static final Path ROUTES = writeRoutes();

    @LocalServerPort
    int port;

    @Autowired
    RequestLogRepository repository;

    WebTestClient client;

    static MockWebServer startUpstream() {
        MockWebServer server = new MockWebServer();
        try {
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Path writeRoutes() {
        String base = UPSTREAM.url("/").toString();
        String yaml = """
                defaults:
                  backendTimeoutMs: 1000
                  mirror:
                    enabled: false
                    ratio: 0
                    url: %s
                    path: /mirror/predict
                    timeoutMs: 800
                  rateLimit:
                    rps: 0
                    burst: 0
                routes:
                  - id: predict
                    match:
                      path:
                        prefix: /api/predict
                    backend:
                      url: %s
                    mirror:
                      enabled: true
                      ratio: 1.0
                  - id: echo-v2
                    match:
                      path:
                        prefix: /api/echo
                      query:
                        version: v2
                    backend:
                      url: %s
                  - id: echo
                    match:
                      path:
                        prefix: /api/echo
                    backend:
                      url: %s
                  - id: limited
                    match:
                      path:
                        prefix: /api/limited
                    backend:
                      url: %s
                    rateLimit:
                      rps: 1
                      burst: 1
                  - id: down
                    match:
                      path:
                        prefix: /api/down
                    backend:
                      url: http://127.0.0.1:1
                      timeoutMs: 300
                """.formatted(base, base, base, base, base);
        try {
            Path path = Files.createTempFile("ingress-routes", ".yaml");
            Files.writeString(path, yaml, StandardCharsets.UTF_8);
            path.toFile().deleteOnExit();
            return path;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("ingress.routes-file", () -> ROUTES.toString());
    }

    @BeforeEach
    void setUp() throws InterruptedException {
        while (UPSTREAM.takeRequest(10, TimeUnit.MILLISECONDS) != null) {
            // Drain late mirror requests from the previous test.
        }
        client = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .responseTimeout(Duration.ofSeconds(5))
                .build();
    }

    @AfterAll
    static void shutdown() throws IOException {
        UPSTREAM.shutdown();
    }

    @Test
    void forwardsMethodPathQueryHeadersAndBody() throws InterruptedException {
        UPSTREAM.enqueue(new MockResponse()
                .setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setHeader("X-Upstream", "yes")
                .setBody("{\"created\":true}"));

        client.post()
                .uri("/api/echo?version=v2&x=1")
                .header("X-Test", "abc")
                .cookie("session", "beta")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"hello\":\"world\"}")
                .exchange()
                .expectStatus().isEqualTo(201)
                .expectHeader().valueEquals("X-Upstream", "yes")
                .expectBody().json("{\"created\":true}");

        RecordedRequest request = UPSTREAM.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("POST", request.getMethod());
        assertEquals("/api/echo?version=v2&x=1", request.getPath());
        assertEquals("abc", request.getHeader("X-Test"));
        assertEquals("{\"hello\":\"world\"}", request.getBody().readUtf8());
        assertNotNull(request.getHeader("X-Forwarded-For"));
        assertEquals("http", request.getHeader("X-Forwarded-Proto"));
    }

    @Test
    void mirroringDoesNotBlockTheClientResponse() throws InterruptedException {
        UPSTREAM.enqueue(new MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("{\"model_version\":\"v1\",\"probability\":0.85}"));
        UPSTREAM.enqueue(new MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBodyDelay(700, TimeUnit.MILLISECONDS)
                .setBody("{\"model_version\":\"v2-beta\",\"probability\":0.82}"));

        long startedAt = System.currentTimeMillis();
        long started = System.nanoTime();
        client.post()
                .uri("/api/predict")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"user_id\":123}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().json("{\"model_version\":\"v1\",\"probability\":0.85}");
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertTrue(elapsedMs < 600, "main request must not wait for the 700 ms mirror, took " + elapsedMs);

        RecordedRequest prod = UPSTREAM.takeRequest(2, TimeUnit.SECONDS);
        RecordedRequest mirror = UPSTREAM.takeRequest(3, TimeUnit.SECONDS);
        assertNotNull(prod);
        assertNotNull(mirror);
        assertEquals("/api/predict", prod.getPath());
        assertEquals("/mirror/predict", mirror.getPath());
        assertEquals("true", mirror.getHeader("X-Mirror"));
        assertEquals("{\"user_id\":123}", mirror.getBody().readUtf8());

        Boolean match = awaitMatch(startedAt);
        assertNotNull(match, "mirror result should be persisted asynchronously");
        assertFalse(match, "v1 and v2-beta responses must be recorded as a mismatch");
    }

    @Test
    void oversizedBodyReturns413() {
        client.post().uri("/api/echo")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("x".repeat(4096))
                .exchange()
                .expectStatus().isEqualTo(413)
                .expectBody().jsonPath("$.status").isEqualTo(413);
    }

    @Test
    void unknownRouteReturns404() {
        client.get().uri("/nope")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.status").isEqualTo(404);
    }

    @Test
    void rateLimitReturns429() {
        UPSTREAM.enqueue(new MockResponse().setBody("{\"ok\":true}"));
        client.get().uri("/api/limited").exchange().expectStatus().isOk();
        client.get().uri("/api/limited").exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().valueEquals("Retry-After", "1");
    }

    @Test
    void backendFailureReturns503WithRetryAfter() {
        client.get().uri("/api/down")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().valueEquals("Retry-After", "1")
                .expectBody().jsonPath("$.status").isEqualTo(503);
    }

    @Test
    void mirrorTimeoutIsDroppedWithoutAffectingClient() throws InterruptedException {
        UPSTREAM.enqueue(new MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("{\"model_version\":\"v1\"}"));
        UPSTREAM.enqueue(new MockResponse()
                .setBodyDelay(2, TimeUnit.SECONDS)
                .setBody("{\"model_version\":\"v2\"}"));

        long started = System.nanoTime();
        client.post().uri("/api/predict")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().json("{\"model_version\":\"v1\"}");
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        assertTrue(elapsedMs < 600, "timeout of the mirror must not affect the client, took " + elapsedMs);
    }

    private Boolean awaitMatch(long notBeforeMillis) throws InterruptedException {
        for (int i = 0; i < 40; i++) {
            Optional<RequestLog> log = repository.findAll().stream()
                    .filter(entry -> "predict".equals(entry.getRouteId()))
                    .filter(entry -> entry.getCreatedAt() != null
                            && entry.getCreatedAt().toEpochMilli() >= notBeforeMillis)
                    .filter(entry -> entry.getMatchResult() != null)
                    .findFirst();
            if (log.isPresent()) {
                return log.get().getMatchResult();
            }
            Thread.sleep(100);
        }
        return null;
    }
}
