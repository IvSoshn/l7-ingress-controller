package ru.vsu.ingress.circuit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CircuitBreakerTest {

    @Test
    void opensAfterThresholdAndClosesOnProbeSuccess() throws InterruptedException {
        CircuitBreaker breaker = new CircuitBreaker(2, 80);
        assertTrue(breaker.allow());
        breaker.recordFailure();
        assertTrue(breaker.allow());
        breaker.recordFailure();
        assertFalse(breaker.allow());
        assertEquals("OPEN", breaker.state());

        Thread.sleep(120);
        assertTrue(breaker.allow());
        assertEquals("HALF_OPEN", breaker.state());
        breaker.recordSuccess();
        assertEquals("CLOSED", breaker.state());
        assertTrue(breaker.allow());
    }
}
