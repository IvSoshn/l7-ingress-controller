package ru.vsu.ingress.proxy;

/**
 * Raised when a request body exceeds the configured limit.
 */
public class PayloadTooLargeException extends RuntimeException {
    public PayloadTooLargeException(String message) {
        super(message);
    }
}
