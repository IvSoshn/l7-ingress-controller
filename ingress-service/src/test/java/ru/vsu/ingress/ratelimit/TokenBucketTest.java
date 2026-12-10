package ru.vsu.ingress.ratelimit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenBucketTest {

    @Test
    void burstIsAllowedThenLimited() {
        TokenBucket bucket = new TokenBucket(1, 2);
        assertTrue(bucket.tryAcquire());
        assertTrue(bucket.tryAcquire());
        assertFalse(bucket.tryAcquire());
    }

    @Test
    void tokensRefillOverTime() throws InterruptedException {
        TokenBucket bucket = new TokenBucket(20, 1);
        assertTrue(bucket.tryAcquire());
        assertFalse(bucket.tryAcquire());
        Thread.sleep(120);
        assertTrue(bucket.tryAcquire());
    }
}
