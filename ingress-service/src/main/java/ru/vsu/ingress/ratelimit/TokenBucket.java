package ru.vsu.ingress.ratelimit;

/**
 * Thread-safe token bucket. {@code rps <= 0} disables limiting.
 */
public final class TokenBucket {
    private final double capacity;
    private final double refillPerNano;
    private double tokens;
    private long lastRefillNanos;

    public TokenBucket(int rps, int burst) {
        this.capacity = Math.max(1, burst);
        this.refillPerNano = Math.max(0, rps) / 1_000_000_000.0;
        this.tokens = capacity;
        this.lastRefillNanos = System.nanoTime();
    }

    public synchronized boolean tryAcquire() {
        long now = System.nanoTime();
        double elapsed = now - lastRefillNanos;
        if (elapsed > 0) {
            tokens = Math.min(capacity, tokens + elapsed * refillPerNano);
            lastRefillNanos = now;
        }
        if (tokens >= 1.0) {
            tokens -= 1.0;
            return true;
        }
        return false;
    }

    synchronized double availableTokens() {
        return tokens;
    }
}
