package ru.vsu.ingress.mirror;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Compares the production and shadow responses. Identical bytes are a match; otherwise the
 * bodies are parsed as JSON and compared structurally, which removes field-order and
 * whitespace noise. Non-JSON bodies fall back to exact string equality.
 */
@Component
public class ResponseComparator {
    private final ObjectMapper mapper = new ObjectMapper();

    public boolean matches(int prodStatus, int mirrorStatus, String prodBody, String mirrorBody) {
        if (prodStatus != mirrorStatus) {
            return false;
        }
        if (Objects.equals(prodBody, mirrorBody)) {
            return true;
        }
        if (prodBody == null || mirrorBody == null) {
            return false;
        }
        try {
            JsonNode prod = mapper.readTree(prodBody);
            JsonNode mirror = mapper.readTree(mirrorBody);
            return prod.equals(mirror);
        } catch (Exception ignored) {
            return false;
        }
    }
}
