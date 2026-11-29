package ru.vsu.stub;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

@RestController
public class StubController {
    private static final Logger log = LoggerFactory.getLogger(StubController.class);

    // Основной эндпоинт (Продакшн ML-модель v1)
    @PostMapping(value = "/api/predict", consumes = MediaType.ALL_VALUE)
    public String handleProd(@RequestBody(required = false) String body) {
        log.info("Prod ML Model (v1) received: {}", body);
        // Возвращаем JSON как настоящая ML-модель
        return "{\"model_version\": \"v1\", \"prediction\": \"success\", \"probability\": 0.85}";
    }

    // Эндпоинт для зеркалирования (Новая ML-модель v2-beta)
    @PostMapping(value = "/mirror/predict", consumes = MediaType.ALL_VALUE)
    public String handleMirror(@RequestBody(required = false) String body) {
        log.info("MIRROR ML Model (v2-beta) received: {}", body);
        // Новая модель отвечает так же (для успешного теста)
        return "{\"model_version\": \"v1\", \"prediction\": \"success\", \"probability\": 0.85}";
    }
}