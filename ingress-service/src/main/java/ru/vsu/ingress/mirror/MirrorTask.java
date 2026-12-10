package ru.vsu.ingress.mirror;

import ru.vsu.common.routing.CompiledRoute;

import java.util.List;
import java.util.Map;

/**
 * Everything the mirror worker needs. The body is copied before submission, so the main
 * request can complete and release its buffers independently.
 */
public record MirrorTask(
        String requestId,
        CompiledRoute route,
        String method,
        String path,
        String rawQuery,
        Map<String, List<String>> headers,
        byte[] body,
        int prodStatus,
        String prodBody,
        long enqueuedAtNanos
) {
}
