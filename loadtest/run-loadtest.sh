#!/usr/bin/env bash
# Reproducible A/B load test: baseline (mirroring off) vs mirroring on.
# Requires Docker + Docker Compose. Results are written to loadtest/results/.
set -euo pipefail

cd "$(dirname "$0")/.."
mkdir -p loadtest/results

RATE="${RATE:-200}"
DURATION="${DURATION:-30s}"
K6_IMAGE="${K6_IMAGE:-grafana/k6:latest}"
SUFFIX="${SUFFIX:-}"

wait_healthy() {
  echo "Waiting for ingress health..."
  for _ in $(seq 1 60); do
    if curl -fsS http://localhost:8080/actuator/health >/dev/null 2>&1; then
      return 0
    fi
    sleep 2
  done
  echo "Ingress did not become healthy" >&2
  exit 1
}

run_k6() {
  local label="$1"
  echo "Running k6: ${label} (${RATE} req/s for ${DURATION})"
  docker run --rm --add-host=host.docker.internal:host-gateway \
    -e BASE_URL=http://host.docker.internal:8080 \
    -e RATE="${RATE}" \
    -e DURATION="${DURATION}" \
    -v "${PWD}/loadtest:/scripts" \
    -v "${PWD}/loadtest/results:/results" \
    "${K6_IMAGE}" run --summary-export "/results/${label}${SUFFIX}.json" /scripts/k6.js
}

echo "== Baseline: mirroring disabled =="
docker compose -f docker-compose.yaml -f docker-compose.baseline.yaml up -d --build
wait_healthy
run_k6 baseline

echo "== Experiment: 10% mirroring =="
docker compose -f docker-compose.yaml up -d --build
wait_healthy
run_k6 mirror

echo "== Done =="
echo "Summaries: loadtest/results/baseline${SUFFIX}.json, loadtest/results/mirror${SUFFIX}.json"
python loadtest/analyze.py "loadtest/results/baseline${SUFFIX}.json" "loadtest/results/mirror${SUFFIX}.json" || true
python loadtest/drop_report.py || true
