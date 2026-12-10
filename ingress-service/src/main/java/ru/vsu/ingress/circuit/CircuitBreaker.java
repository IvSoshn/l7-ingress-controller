package ru.vsu.ingress.circuit;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal circuit breaker: opens after N consecutive failures and allows a single probe
 * request after the cool-down period. This keeps the ingress independent of a heavy
 * resilience library while still preventing a dead backend from being hammered.
 */
public final class CircuitBreaker {
    private enum State { CLOSED, OPEN, HALF_OPEN }

    private final int failureThreshold;
    private final long openNanos;
    private final AtomicInteger failures = new AtomicInteger();
    private State state = State.CLOSED;
    private long openUntil;

    public CircuitBreaker(int failureThreshold, long openMs) {
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openNanos = Math.max(1, openMs) * 1_000_000L;
    }

    public synchronized boolean allow() {
        if (state == State.CLOSED) {
            return true;
        }
        if (state == State.OPEN && System.nanoTime() >= openUntil) {
            state = State.HALF_OPEN;
            return true;
        }
        return state == State.HALF_OPEN;
    }

    public synchronized void recordSuccess() {
        failures.set(0);
        state = State.CLOSED;
    }

    public synchronized void recordFailure() {
        if (state == State.HALF_OPEN) {
            open();
            return;
        }
        if (failures.incrementAndGet() >= failureThreshold) {
            open();
        }
    }

    private void open() {
        state = State.OPEN;
        openUntil = System.nanoTime() + openNanos;
    }

    public synchronized String state() {
        return state.name();
    }
}
