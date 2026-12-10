package ru.vsu.ingress.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Runtime settings of the ingress service.
 */
@ConfigurationProperties(prefix = "ingress")
public class IngressProperties {
    private String routesFile = "config/routes.yaml";
    private long reloadIntervalMs = 2_000;
    private int maxBodyBytes = 1_048_576;
    private boolean persistenceEnabled = true;
    private int persistenceQueueCapacity = 10_000;
    private final Mirror mirror = new Mirror();
    private final CircuitBreaker circuitBreaker = new CircuitBreaker();

    public String getRoutesFile() { return routesFile; }
    public void setRoutesFile(String routesFile) { this.routesFile = routesFile; }

    public long getReloadIntervalMs() { return reloadIntervalMs; }
    public void setReloadIntervalMs(long reloadIntervalMs) { this.reloadIntervalMs = reloadIntervalMs; }

    public int getMaxBodyBytes() { return maxBodyBytes; }
    public void setMaxBodyBytes(int maxBodyBytes) { this.maxBodyBytes = maxBodyBytes; }

    public boolean isPersistenceEnabled() { return persistenceEnabled; }
    public void setPersistenceEnabled(boolean persistenceEnabled) { this.persistenceEnabled = persistenceEnabled; }

    public int getPersistenceQueueCapacity() { return persistenceQueueCapacity; }
    public void setPersistenceQueueCapacity(int persistenceQueueCapacity) { this.persistenceQueueCapacity = persistenceQueueCapacity; }

    public Mirror getMirror() { return mirror; }
    public CircuitBreaker getCircuitBreaker() { return circuitBreaker; }

    public static class Mirror {
        private Boolean enabled;
        private Double ratio;
        private int workers = 4;
        private int queueCapacity = 1_000;
        private int timeoutMs = 1_000;

        public Boolean getEnabled() { return enabled; }
        public void setEnabled(Boolean enabled) { this.enabled = enabled; }
        public Double getRatio() { return ratio; }
        public void setRatio(Double ratio) { this.ratio = ratio; }
        public int getWorkers() { return workers; }
        public void setWorkers(int workers) { this.workers = workers; }
        public int getQueueCapacity() { return queueCapacity; }
        public void setQueueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; }
        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }
    }

    public static class CircuitBreaker {
        private int failureThreshold = 5;
        private long openMs = 10_000;

        public int getFailureThreshold() { return failureThreshold; }
        public void setFailureThreshold(int failureThreshold) { this.failureThreshold = failureThreshold; }
        public long getOpenMs() { return openMs; }
        public void setOpenMs(long openMs) { this.openMs = openMs; }
    }
}
