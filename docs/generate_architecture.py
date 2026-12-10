#!/usr/bin/env python3
"""Generate a clean architecture diagram for the report."""
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import FancyBboxPatch


def box(axis, x, y, w, h, title, lines, color="#dce9f7"):
    patch = FancyBboxPatch((x, y), w, h, boxstyle="round,pad=0.02,rounding_size=0.03",
                           linewidth=1.2, edgecolor="#2f4b6e", facecolor=color)
    axis.add_patch(patch)
    axis.text(x + w / 2, y + h - 0.045, title, ha="center", va="top",
              fontsize=10.5, fontweight="bold", color="#1d3557")
    axis.text(x + w / 2, y + h - 0.185, "\n".join(lines), ha="center", va="top",
              fontsize=8.0, color="#243b53", linespacing=1.5)


def arrow(axis, start, end, label="", style="->", color="#3a6ea5", rad=0.0):
    props = dict(arrowstyle=style, color=color, lw=1.4)
    if rad:
        props["connectionstyle"] = f"arc3,rad={rad}"
    axis.annotate("", xy=end, xytext=start, arrowprops=props)
    if label and not rad:
        axis.text((start[0] + end[0]) / 2, (start[1] + end[1]) / 2 + 0.025,
                  label, ha="center", va="bottom", fontsize=8, color="#3a6ea5")


def main():
    figure, axis = plt.subplots(figsize=(13, 7.2))
    axis.set_xlim(0, 13)
    axis.set_ylim(0, 7.2)
    axis.axis("off")

    box(axis, 0.2, 4.9, 1.7, 1.2, "Client", ["HTTP/1.1", "any method"], "#e8f1e4")
    box(axis, 2.7, 4.6, 3.5, 1.9, "Ingress :8080",
        ["RouteMatcher: exact / prefix trie / regex", "header, query, cookie, method filters",
         "token bucket + circuit breaker", "pooled WebClient, timeouts"], "#dce9f7")
    box(axis, 3.0, 1.4, 2.9, 1.7, "Async persistence",
        ["bounded queue + 1 writer", "JPA / PostgreSQL", "never blocks event loop"], "#f4e9d8")
    box(axis, 7.0, 4.6, 2.9, 1.9, "Mirror dispatcher",
        ["ratio sampling", "bounded queue + fixed pool", "per-call timeout, at-most-once",
         "JSON-aware comparison"], "#f7e1e1")
    box(axis, 10.6, 4.9, 2.2, 1.2, "Prod / shadow", ["stub-service :8081", "v1 and v2-beta"], "#e8f1e4")
    box(axis, 10.6, 2.3, 2.2, 1.2, "Prometheus", ["scrape 5 s", "histograms"], "#fff3cd")
    box(axis, 10.6, 0.6, 2.2, 1.1, "Grafana", ["dashboards", "p50/p95/p99"], "#ffe8cc")
    box(axis, 0.2, 2.6, 1.9, 1.4, "Config", ["routes.yaml", "hot reload", "last-known-good"], "#eee2f7")

    arrow(axis, (1.9, 5.5), (2.7, 5.5), "request")
    arrow(axis, (6.2, 5.85), (7.0, 5.85), "10% sample")
    arrow(axis, (6.2, 6.25), (10.6, 6.25), "", rad=-0.22)
    axis.text(8.4, 6.95, "proxy", ha="center", va="bottom", fontsize=8, color="#3a6ea5")
    arrow(axis, (9.9, 5.25), (10.6, 5.25), "shadow")
    arrow(axis, (4.5, 4.6), (4.5, 3.1), "async log")
    arrow(axis, (6.2, 4.8), (10.6, 3.25), "metrics", "->")
    arrow(axis, (10.6, 2.5), (10.6, 1.8), "query")
    arrow(axis, (2.1, 3.3), (2.7, 4.9), "reload")

    axis.text(6.35, 0.2, "Client response never waits for the mirror or the database",
              ha="center", fontsize=10, style="italic", color="#6b2d2d")
    figure.tight_layout()
    out = Path("images/architecture.png")
    out.parent.mkdir(parents=True, exist_ok=True)
    figure.savefig(out, dpi=170, bbox_inches="tight")
    print(f"written {out}")


if __name__ == "__main__":
    main()
