#!/usr/bin/env python3
"""Compare two k6 summary exports (baseline vs mirror) and render a chart."""
import json
import sys
from pathlib import Path

METRICS = ["p50", "p95", "p99"]


def load(path: str) -> dict:
    with open(path, encoding="utf-8") as handle:
        data = json.load(handle)
    metrics = data.get("metrics", data)

    def values(name: str) -> dict:
        metric = metrics.get(name, {})
        return metric.get("values", metric)

    duration = values("http_req_duration")
    requests = values("http_reqs")
    failed = values("http_req_failed")
    return {
        "p50": duration.get("med") or duration.get("p(50)") or 0.0,
        "p95": duration.get("p(95)") or 0.0,
        "p99": duration.get("p(99)") or 0.0,
        "avg": duration.get("avg") or 0.0,
        "max": duration.get("max") or 0.0,
        "rps": requests.get("rate") or 0.0,
        "count": requests.get("count") or 0,
        "failed_rate": (failed.get("rate") if failed.get("rate") is not None
                        else failed.get("value") or 0.0) * 100.0,
    }


def percent(after: float, before: float) -> float:
    if before == 0:
        return 0.0
    return (after - before) / before * 100.0


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: analyze.py baseline.json mirror.json", file=sys.stderr)
        return 2
    baseline_path, mirror_path = sys.argv[1], sys.argv[2]
    baseline = load(baseline_path)
    mirror = load(mirror_path)

    print(f"{'metric':<18}{'baseline':>12}{'mirror':>12}{'delta %':>12}")
    print("-" * 54)
    for key in ("p50", "p95", "p99", "avg", "max"):
        print(f"{key + ' (ms)':<18}{baseline[key]:>12.2f}{mirror[key]:>12.2f}"
              f"{percent(mirror[key], baseline[key]):>12.2f}")
    for key in ("rps", "failed_rate"):
        print(f"{key:<18}{baseline[key]:>12.2f}{mirror[key]:>12.2f}"
              f"{percent(mirror[key], baseline[key]):>12.2f}")
    print(f"{'requests':<18}{baseline['count']:>12.0f}{mirror['count']:>12.0f}")

    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except Exception as error:
        print(f"\nmatplotlib is not available ({error}); table only.")
        return 0

    out = Path(baseline_path).parent / "comparison.png"
    figure, axes = plt.subplots(1, 3, figsize=(15, 4.5))

    labels = ["p50", "p95", "p99"]
    x = range(len(labels))
    width = 0.36
    axes[0].bar([i - width / 2 for i in x], [baseline[k] for k in labels], width, label="baseline")
    axes[0].bar([i + width / 2 for i in x], [mirror[k] for k in labels], width, label="mirror 10%")
    axes[0].set_xticks(list(x), labels)
    axes[0].set_ylabel("latency, ms")
    axes[0].set_title("Latency percentiles")
    axes[0].legend()
    axes[0].grid(axis="y", alpha=0.3)

    axes[1].bar(["baseline", "mirror"], [baseline["rps"], mirror["rps"]], color=["#4c72b0", "#dd8452"])
    axes[1].set_ylabel("requests/sec")
    axes[1].set_title("Throughput")
    axes[1].grid(axis="y", alpha=0.3)

    overhead = [percent(mirror[k], baseline[k]) for k in labels]
    axes[2].bar(labels, overhead, color="#55a868")
    axes[2].axhline(5, color="red", linestyle="--", label="5% target")
    axes[2].set_ylabel("delta, %")
    axes[2].set_title("Mirroring overhead")
    axes[2].legend()
    axes[2].grid(axis="y", alpha=0.3)

    figure.tight_layout()
    figure.savefig(out, dpi=150)
    print(f"\nchart written to {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
