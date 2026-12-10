package ru.vsu.common.config;

import java.util.List;

/**
 * A single declarative route.
 */
public class RouteDefinition {
    private String id;
    private int priority;
    private List<String> methods;
    private Match match;
    private BackendConfig backend;
    private MirrorConfig mirror;
    private RateLimitConfig rateLimit;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }

    public List<String> getMethods() {
        return methods;
    }

    public void setMethods(List<String> methods) {
        this.methods = methods;
    }

    public Match getMatch() {
        return match;
    }

    public void setMatch(Match match) {
        this.match = match;
    }

    public BackendConfig getBackend() {
        return backend;
    }

    public void setBackend(BackendConfig backend) {
        this.backend = backend;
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
