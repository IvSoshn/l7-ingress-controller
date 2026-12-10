package ru.vsu.common.config;

/**
 * Upstream definition. {@code url} is a base URL, e.g. {@code http://stub:8081}.
 */
public class BackendConfig {
    private String url;
    private int timeoutMs;
    private String stripPrefix;

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public String getStripPrefix() {
        return stripPrefix;
    }

    public void setStripPrefix(String stripPrefix) {
        this.stripPrefix = stripPrefix;
    }
}
