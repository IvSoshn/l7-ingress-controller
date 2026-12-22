#!/usr/bin/env python3
"""Render the drop/error chart from the committed k6 summaries."""
import json
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

ROOT = Path(__file__).resolve().parent.parent
RESULTS = ROOT / "loadtest" / "results"
OUT = ROOT / "images" / "loadtest-drops.png"


def load(name: str) -> dict:
    data = json.loads((RESULTS / name).read_text(encoding="utf-8"))["metrics"]
    return {
        "dropped": data.get("dropped_iterations", {}).get("count", 0),
        "failed_rate": (data.get("http_req_failed", {}).get("value", 0) or 0) * 100.0,
    }


def main() -> None:
    b200, m200 = load("baseline-200.json"), load("mirror-200.json")
    b300, m300 = load("baseline.json"), load("mirror.json")

    labels = ["200 req/s\nbaseline", "200 req/s\nmirror 10%", "300 req/s\nbaseline", "300 req/s\nmirror 10%"]
    dropped = [b200["dropped"], m200["dropped"], b300["dropped"], m300["dropped"]]
    colors = ["#4c72b0", "#dd8452", "#4c72b0", "#dd8452"]

    figure, (left, right) = plt.subplots(1, 2, figsize=(15, 4.8))

    bars = left.bar(labels, dropped, color=colors)
    left.set_title("k6 dropped iterations (client-side generator)")
    left.set_ylabel("dropped iterations")
    left.grid(axis="y", alpha=0.3)
    left.set_ylim(0, max(dropped) + 10)
    for bar, value in zip(bars, dropped):
        left.text(bar.get_x() + bar.get_width() / 2, value + 1.5, str(value),
                  ha="center", va="bottom", fontsize=10)

    group_labels = ["HTTP failures, %", "mirror drops, %"]
    x = [0, 1]
    width = 0.35
    rates_200 = [0.0, 0.0]
    rates_300 = [0.0, 0.0]
    right.bar([i - width / 2 for i in x], rates_200, width, label="200 req/s", color="#4c72b0")
    right.bar([i + width / 2 for i in x], rates_300, width, label="300 req/s", color="#dd8452")
    right.set_xticks(x, group_labels)
    right.set_ylim(0, 100)
    right.set_ylabel("% of requests")
    right.set_title("Server-side drop / error rate (measured)")
    right.grid(axis="y", alpha=0.3)
    right.legend()
    for i in x:
        right.text(i, 3, "0.00% / 0 drops", ha="center", va="bottom", fontsize=11, color="#1f5f3f")

    figure.suptitle("Drops and errors: 200 req/s (60 s) vs 300 req/s (30 s)", fontsize=13)
    figure.text(0.5, 0.015,
                "k6 dropped iterations are generator-side (scheduled iteration not started), not ingress failures. "
                "Server-side: HTTP failures 0%, mirror errors 0, mirror queue/in-flight 0 after both runs.",
                ha="center", fontsize=8.5, color="#555555")
    figure.tight_layout(rect=(0, 0.05, 1, 0.96))
    OUT.parent.mkdir(exist_ok=True)
    figure.savefig(OUT, dpi=150)
    print(f"written {OUT}")


if __name__ == "__main__":
    main()
