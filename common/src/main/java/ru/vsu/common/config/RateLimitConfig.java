package ru.vsu.common.config;

/**
 * Token-bucket rate limit. Zero/absent means "no limit".
 */
public class RateLimitConfig {
    private Integer rps;
    private Integer burst;

    public Integer getRps() {
        return rps;
    }

    public void setRps(Integer rps) {
        this.rps = rps;
    }

    public Integer getBurst() {
        return burst;
    }

    public void setBurst(Integer burst) {
        this.burst = burst;
    }
}
