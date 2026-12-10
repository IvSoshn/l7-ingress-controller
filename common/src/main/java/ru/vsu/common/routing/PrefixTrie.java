package ru.vsu.common.routing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Prefix trie over path segments. Exact and regex routes are indexed separately by
 * {@link RouteMatcher}.
 */
final class PrefixTrie {
    private final Node root = new Node();

    void add(String prefix, CompiledRoute route) {
        Node node = root;
        for (String segment : Paths.segments(prefix)) {
            node = node.children.computeIfAbsent(segment, ignored -> new Node());
        }
        node.routes.add(route);
    }

    List<CompiledRoute> match(String path) {
        List<CompiledRoute> result = new ArrayList<>(root.routes);
        Node node = root;
        for (String segment : Paths.segments(path)) {
            node = node.children.get(segment);
            if (node == null) {
                break;
            }
            result.addAll(node.routes);
        }
        return result;
    }

    private static final class Node {
        private final Map<String, Node> children = new HashMap<>();
        private final List<CompiledRoute> routes = new ArrayList<>();
    }
}
