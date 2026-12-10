package ru.vsu.ingress.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.vsu.common.config.Defaults;
import ru.vsu.common.config.MirrorConfig;
import ru.vsu.common.config.RouteConfig;
import ru.vsu.common.routing.RouteMatcher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads routes from an external YAML file and swaps an immutable {@link RouteMatcher}
 * atomically. A failed reload keeps the previous configuration, so a bad edit never takes
 * the ingress down. Environment placeholders ({@code ${NAME:default}}) are expanded before
 * parsing, which makes the same file usable for baseline and mirror load tests.
 */
@Component
public class RouteConfigLoader {
    private static final Logger log = LoggerFactory.getLogger(RouteConfigLoader.class);
    private static final Pattern ENV_PLACEHOLDER =
            Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)(?::([^}]*))?}");

    private final IngressProperties properties;
    private final IngressMetrics metrics;
    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory());
    private final AtomicReference<RouteMatcher> current = new AtomicReference<>(RouteMatcher.compile(new RouteConfig()));

    private volatile FileTime lastModified;
    private volatile long lastSize = -1;
    private volatile long version;

    public RouteConfigLoader(IngressProperties properties, IngressMetrics metrics) {
        this.properties = properties;
        this.metrics = metrics;
    }

    @PostConstruct
    public void start() {
        reload(true);
    }

    @Scheduled(fixedDelayString = "${ingress.reload-interval-ms:2000}")
    public void watch() {
        reload(false);
    }

    public RouteMatcher matcher() {
        return current.get();
    }

    public long version() {
        return version;
    }

    private void reload(boolean force) {
        Source source = resolveSource();
        if (source == null) {
            log.warn("Routes file '{}' not found; keeping current configuration", properties.getRoutesFile());
            metrics.configReloadFailed();
            return;
        }
        try {
            if (!force && !source.changed()) {
                return;
            }
            String yaml = expandEnvironment(source.read());
            RouteConfig config = mapper.readValue(yaml, RouteConfig.class);
            applyGlobalMirrorOverrides(config);
            RouteMatcher matcher = RouteMatcher.compile(config);
            current.set(matcher);
            version = System.currentTimeMillis();
            metrics.configReloadSuccess(matcher.routes().size());
            log.info("Routes reloaded: {} route(s), source={}", matcher.routes().size(), source.description());
        } catch (Exception e) {
            metrics.configReloadFailed();
            log.error("Failed to reload routes from {}; keeping previous configuration: {}",
                    source.description(), e.getMessage());
        }
    }

    private void applyGlobalMirrorOverrides(RouteConfig config) {
        if (config.getDefaults() == null) {
            config.setDefaults(new Defaults());
        }
        MirrorConfig mirror = config.getDefaults().getMirror();
        if (mirror == null) {
            mirror = new MirrorConfig();
            config.getDefaults().setMirror(mirror);
        }
        if (properties.getMirror().getEnabled() != null) {
            mirror.setEnabled(properties.getMirror().getEnabled());
        }
        if (properties.getMirror().getRatio() != null) {
            mirror.setRatio(properties.getMirror().getRatio());
        }
        if (mirror.getTimeoutMs() == null) {
            mirror.setTimeoutMs(properties.getMirror().getTimeoutMs());
        }
    }

    private Source resolveSource() {
        String location = properties.getRoutesFile();
        if (location == null || location.isBlank()) {
            location = "config/routes.yaml";
        }
        if (location.startsWith("classpath:")) {
            String resource = location.substring("classpath:".length());
            ClassPathResource classPathResource = new ClassPathResource(resource);
            if (!classPathResource.exists()) {
                return null;
            }
            return new ClasspathSource(classPathResource, location);
        }
        Path path = Path.of(location);
        if (Files.isRegularFile(path)) {
            return new FileSource(path);
        }
        ClassPathResource fallback = new ClassPathResource("routes.yaml");
        if (fallback.exists()) {
            log.info("External routes file '{}' not found, using classpath:routes.yaml", location);
            return new ClasspathSource(fallback, "classpath:routes.yaml");
        }
        return null;
    }

    private String expandEnvironment(String value) {
        Matcher matcher = ENV_PLACEHOLDER.matcher(value);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            String fallback = matcher.group(2);
            String replacement = System.getenv(name);
            if (replacement == null) {
                replacement = fallback == null ? "" : fallback;
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private interface Source {
        String read() throws IOException;
        boolean changed() throws IOException;
        String description();
    }

    private final class FileSource implements Source {
        private final Path path;

        private FileSource(Path path) {
            this.path = path;
        }

        @Override
        public String read() throws IOException {
            lastModified = Files.getLastModifiedTime(path);
            lastSize = Files.size(path);
            return Files.readString(path, StandardCharsets.UTF_8);
        }

        @Override
        public boolean changed() throws IOException {
            FileTime modified = Files.getLastModifiedTime(path);
            long size = Files.size(path);
            return !modified.equals(lastModified) || size != lastSize;
        }

        @Override
        public String description() {
            return path.toAbsolutePath().toString();
        }
    }

    private static final class ClasspathSource implements Source {
        private final ClassPathResource resource;
        private final String description;

        private ClasspathSource(ClassPathResource resource, String description) {
            this.resource = resource;
            this.description = description;
        }

        @Override
        public String read() throws IOException {
            try (InputStream input = resource.getInputStream()) {
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
        }

        @Override
        public boolean changed() {
            // Classpath resources are immutable in a packaged jar; always re-read when used.
            return true;
        }

        @Override
        public String description() {
            return description;
        }
    }
}
