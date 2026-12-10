package ru.vsu.common.routing;

public record RouteMatch(CompiledRoute route, String matchedBy, int score) {
}
