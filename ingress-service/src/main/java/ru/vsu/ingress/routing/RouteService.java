package ru.vsu.ingress.routing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.InputStream;

@Service
public class RouteService {
    private static final Logger log = LoggerFactory.getLogger(RouteService.class);
    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory());
    
    private RouteConfig currentConfig;

    public RouteService() {
        loadConfig();
    }

    // Загружаем конфиг каждые 5 секунд
    @Scheduled(fixedRate = 5000)
    public void watchConfig() {
        // Проверяем, существует ли ресурс в classpath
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

    public String resolveBackend(String path) {
        if (currentConfig == null) return "http://localhost:8081"; // fallback

        for (RouteConfig.Route route : currentConfig.getRoutes()) {
            if (route.getPath().getExact() != null && path.equals(route.getPath().getExact())) {
                return route.getBackend();
            }
            if (route.getPath().getPrefix() != null && path.startsWith(route.getPath().getPrefix())) {
                return route.getBackend();
            }
        }
        return null; 
    }
}