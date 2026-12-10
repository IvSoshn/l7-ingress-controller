package ru.vsu.ingress.proxy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.nio.charset.StandardCharsets;

/**
 * Safety net for errors raised before the proxy service can build its own response.
 */
@RestControllerAdvice
public class GlobalErrorHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalErrorHandler.class);

    @ExceptionHandler({DataBufferLimitException.class, PayloadTooLargeException.class})
    public ResponseEntity<byte[]> payloadTooLarge(Exception error) {
        return json(HttpStatus.PAYLOAD_TOO_LARGE, "request body too large");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<byte[]> unexpected(Exception error) {
        log.error("Unhandled ingress error", error);
        return json(HttpStatus.INTERNAL_SERVER_ERROR, "internal ingress error");
    }

    private static ResponseEntity<byte[]> json(HttpStatus status, String message) {
        byte[] body = ("{\"status\":" + status.value() + ",\"error\":\"" + status.getReasonPhrase()
                + "\",\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return ResponseEntity.status(status).headers(headers).body(body);
    }
}
