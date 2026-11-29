package ru.vsu.stub;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

@RestController
public class StubController {
    private static final Logger log = LoggerFactory.getLogger(StubController.class);

    // Основной эндпоинт (имитация прода)
    @PostMapping(value = "/api/**", consumes = MediaType.ALL_VALUE)
    public String handleProd(@RequestBody(required = false) String body) {
        log.info("Prod received: {}", body);
        return "Prod response. Body was: " + body;
    }

    // Эндпоинт для зеркалирования (имитация тестовой среды)
    @PostMapping(value = "/mirror", consumes = MediaType.ALL_VALUE)
    public String handleMirror(@RequestBody(required = false) String body) {
        log.info("MIRROR received: {}", body);
        return "Mirror response";
    }
}