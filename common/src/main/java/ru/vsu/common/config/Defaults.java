package ru.vsu.common.config;

/**
 * Values inherited by routes that do not override them.
 */
public class Defaults {
    private int backendTimeoutMs = 2_000;
    private MirrorConfig mirror = new MirrorConfig();
    private RateLimitConfig rateLimit = new RateLimitConfig();

    public int getBackendTimeoutMs() {
        return backendTimeoutMs;
    }

    public void setBackendTimeoutMs(int backendTimeoutMs) {
        this.backendTimeoutMs = backendTimeoutMs;
    }

    public MirrorConfig getMirror() {
        return mirror;
    }

    public void setMirror(MirrorConfig mirror) {
        this.mirror = mirror;
    }

    public RateLimitConfig getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(RateLimitConfig rateLimit) {
        this.rateLimit = rateLimit;
    }
}
