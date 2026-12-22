# Load testing

The scripts in this directory are reproducible A/B experiments, not a single demo run.

## Method

- Load generator: k6 in a container, constant-arrival-rate scenario.
- Target: `POST /api/predict` on the ingress (`http://localhost:8080`).
- Payload: JSON ML request (~200 bytes).
- Configurations:
  - **baseline** — `MIRROR_ENABLED=false`, `MIRROR_RATIO=0`;
  - **mirror 10%** — `MIRROR_ENABLED=true`, `MIRROR_RATIO=0.1`.
- Duration: 30 s per run (override with `DURATION`), measured after the stack is healthy.
- The same compose stack, host, JVM and stub are used for both runs. The ingress is recreated
  between runs so the only changed variable is mirroring.
- Warm-up is handled by the constant-arrival-rate executor: VUs ramp to the requested rate,
  and the first seconds are visible in Prometheus but not trimmed from the k6 summary. For
  stricter experiments, run each configuration three times and discard the first run.

## Run

```bash
# Linux/macOS: the committed 200 req/s / 60 s run
SUFFIX=-200 RATE=200 DURATION=60s ./loadtest/run-loadtest.sh

# Windows
$env:SUFFIX="-200"; $env:RATE=200; $env:DURATION="60s"; .\loadtest\run-loadtest.ps1

# 300 req/s / 30 s run (no SUFFIX → baseline.json / mirror.json)
RATE=300 DURATION=30s ./loadtest/run-loadtest.sh
```

Summaries are written to `loadtest/results/baseline${SUFFIX}.json` and
`loadtest/results/mirror${SUFFIX}.json`; `analyze.py` renders `comparison.png`, and
`drop_report.py` renders the server/client drop chart from all four committed summaries.
`loadtest/results/*.png` are local artifacts; the tracked report charts are in `images/`.

## Locust alternative

```bash
pip install -r loadtest/requirements.txt
locust -f loadtest/locustfile.py --host http://localhost:8080 --users 50 --spawn-rate 5 --run-time 1m --headless --csv loadtest/results/locust
```

`locustfile.py` asserts HTTP 200 and a JSON body with `model_version`; a 429/503/404 is a
failure, so error rates are meaningful.

## What is measured

| Metric | Source |
|---|---|
| p50/p95/p99 latency | k6 `http_req_duration` and Prometheus histogram |
| RPS | k6 `http_reqs.rate` and `rate(ingress_requests_total[1m])` |
| error rate | k6 `http_req_failed` and `rate(ingress_errors_total[1m])` |
| mirror volume | `ingress_mirror_requests_total`, `ingress_mirror_completed_total` |
| mirror drops | `ingress_mirror_dropped_total{reason}` |
| mirror mismatch | `ingress_mirror_mismatch_total` |
| CPU / heap | `process_cpu_usage`, `jvm_memory_used_bytes{area="heap"}` |

## Measured on the reference host (2026-12-10)

Host: Windows 10 26H2, i5-12450H (8C/12T), 16 GB RAM, Docker Desktop 29.9.3 / k6 v2.4.0.

| Scenario | baseline p99 | mirror 10% p99 | Δ p99 | failures |
|---|---:|---:|---:|---:|
| 200 req/s, 60 s | 9.23 ms | 9.09 ms | −1.45% | 0% |
| 300 req/s, 30 s | 12.37 ms | 42.06 ms | +240% | 0% |

At 200 req/s the p99 difference is within run-to-run noise. At 300 req/s the p50/p95 stayed
flat but the tail degraded; mirror queue/in-flight were 0 and no mirror errors were recorded.
This is treated as the prototype's headroom limit, not hidden. See REPORT.md §9 for the full
discussion.

## Limitations

- The load generator runs on the same host as the stack (Docker Desktop on Windows). This is
  acceptable for a relative A/B comparison but not for absolute capacity numbers.
- The stub returns a constant payload and does no real ML inference. The test measures ingress
  and mirroring overhead, not model latency.
- The database is a single PostgreSQL container; persistence is asynchronous but not free.
- No TLS/HTTP/2 is exercised.
