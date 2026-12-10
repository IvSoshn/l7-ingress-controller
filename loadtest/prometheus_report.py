#!/usr/bin/env python3
"""Fetch ingress CPU/heap/RPS/mirror series from Prometheus and render a chart."""
import json
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path


def query_range(base: str, expression: str, start: float, end: float, step: int = 5):
    params = urllib.parse.urlencode({
        "query": expression,
        "start": start,
        "end": end,
        "step": step,
    })
    with urllib.request.urlopen(f"{base}/api/v1/query_range?{params}", timeout=15) as response:
        payload = json.load(response)
    if payload.get("status") != "success":
        raise RuntimeError(payload)
    result = payload["data"]["result"]
    return result[0]["values"] if result else []


def main() -> int:
    base = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:9090"
    minutes = float(sys.argv[2]) if len(sys.argv) > 2 else 3.0
    end = time.time()
    start = end - minutes * 60

    series = {
        "CPU (cores)": ("process_cpu_usage{job=\"ingress\"}", 1.0),
        "Heap (MiB)": ("sum(jvm_memory_used_bytes{job=\"ingress\",area=\"heap\"}) / 1024 / 1024", 1.0),
        "RPS": ("sum(rate(ingress_requests_total[1m]))", 1.0),
        "Mirror RPS": ("sum(rate(ingress_mirror_requests_total[1m]))", 1.0),
    }
    data = {name: query_range(base, expr, start, end) for name, (expr, _) in series.items()}

    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except Exception as error:
        print(f"matplotlib unavailable: {error}")
        for name, points in data.items():
            values = [float(value) for _, value in points]
            if values:
                print(f"{name}: max={max(values):.3f} avg={sum(values) / len(values):.3f}")
        return 0

    figure, axes = plt.subplots(2, 2, figsize=(14, 8))
    for axis, (name, points) in zip(axes.flat, data.items()):
        times = [time.strftime("%H:%M:%S", time.localtime(float(timestamp))) for timestamp, _ in points]
        values = [float(value) * series[name][1] for _, value in points]
        axis.plot(times, values, linewidth=1.6)
        axis.set_title(name)
        axis.grid(alpha=0.3)
        axis.tick_params(axis="x", labelrotation=45, labelsize=8)
        if values:
            axis.set_ylim(bottom=0)
    figure.suptitle("Ingress resources and mirroring (Prometheus, 5 s step)")
    figure.tight_layout()
    out = Path("loadtest/results/resources.png")
    figure.savefig(out, dpi=150)
    print(f"chart written to {out}")
    for name, points in data.items():
        values = [float(value) for _, value in points]
        if values:
            print(f"{name}: max={max(values):.3f} avg={sum(values) / len(values):.3f}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
