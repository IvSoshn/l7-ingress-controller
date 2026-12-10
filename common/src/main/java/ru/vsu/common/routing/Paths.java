package ru.vsu.common.routing;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Segment-aware path helpers. A prefix only matches on a segment boundary:
 * {@code /api/predict} matches {@code /api/predict/42} but not {@code /api/predictXYZ}.
 */
public final class Paths {
    private Paths() {
    }

    public static String normalize(String path) {
        if (path == null || path.isBlank()) {
            return "/";
        }
        String value = path;
        int query = value.indexOf('?');
        if (query >= 0) {
            value = value.substring(0, query);
        }
        if (!value.startsWith("/")) {
            value = "/" + value;
        }
        while (value.length() > 1 && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    public static String[] segments(String path) {
        String normalized = normalize(path);
        if ("/".equals(normalized)) {
            return new String[0];
        }
        return Arrays.stream(normalized.substring(1).split("/"))
                .filter(segment -> !segment.isEmpty())
                .toArray(String[]::new);
    }

    public static boolean hasPrefix(String path, String prefix) {
        String normalizedPath = normalize(path);
        String normalizedPrefix = normalize(prefix);
        if ("/".equals(normalizedPrefix)) {
            return true;
        }
        if (normalizedPath.equals(normalizedPrefix)) {
            return true;
        }
        if (!normalizedPath.startsWith(normalizedPrefix)) {
            return false;
        }
        return normalizedPath.charAt(normalizedPrefix.length()) == '/';
    }

    public static String withoutPrefix(String path, String prefix) {
        if (prefix == null || prefix.isBlank() || "/".equals(prefix)) {
            return normalize(path);
        }
        String normalizedPath = normalize(path);
        String normalizedPrefix = normalize(prefix);
        if (normalizedPath.equals(normalizedPrefix)) {
            return "/";
        }
        if (hasPrefix(normalizedPath, normalizedPrefix)) {
            String remainder = normalizedPath.substring(normalizedPrefix.length());
            return remainder.isEmpty() ? "/" : remainder;
        }
        return normalizedPath;
    }

    static List<String> split(String path) {
        String[] segments = segments(path);
        List<String> result = new ArrayList<>(segments.length);
        for (String segment : segments) {
            result.add(segment);
        }
        return result;
    }
}
