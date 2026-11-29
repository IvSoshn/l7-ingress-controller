package ru.vsu.ingress.routing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.Map;

@Service
public class RouteService {
    private static final Logger log = LoggerFactory.getLogger(RouteService.class);
    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory());
    private RouteConfig currentConfig;

    public RouteService() {
        loadConfig();
    }

    @Scheduled(fixedRate = 5000)
    public void watchConfig() {
        if (new ClassPathResource("routes.yaml").exists()) {
            loadConfig();
        }
    }

    private void loadConfig() {
        try (InputStream is = new ClassPathResource("routes.yaml").getInputStream()) {
            currentConfig = mapper.readValue(is, RouteConfig.class);
            log.info("Routes configuration reloaded. Total routes: {}", currentConfig.getRoutes().size());
        } catch (Exception e) {
            log.error("Failed to load routes config", e);
        }
    }

    public String resolveBackend(String path, HttpHeaders requestHeaders) {
        if (currentConfig == null) return "http://localhost:8081";

        for (RouteConfig.Route route : currentConfig.getRoutes()) {
            // Проверка пути
            boolean pathMatch = false;
            if (route.getPath().getExact() != null && path.equals(route.getPath().getExact())) {
                pathMatch = true;
            } else if (route.getPath().getPrefix() != null && path.startsWith(route.getPath().getPrefix())) {
                pathMatch = true;
            }

            // Проверка заголовков
            boolean headersMatch = true;
            if (route.getHeaders() != null && !route.getHeaders().isEmpty()) {
                for (Map.Entry<String, String> entry : route.getHeaders().entrySet()) {
                    String headerValue = requestHeaders.getFirst(entry.getKey());
                    if (headerValue == null || !headerValue.equals(entry.getValue())) {
                        headersMatch = false;
                        break;
                    }
                }
            }

            if (pathMatch && headersMatch) {
                return route.getBackend();
            }
        }
        return null;
    }
}