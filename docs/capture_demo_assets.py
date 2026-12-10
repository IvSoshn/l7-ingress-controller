#!/usr/bin/env python3
"""Capture real demo outputs (HTTP, logs, DB, metrics) into demo_assets/."""
import json
import subprocess
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "demo_assets"
OUT.mkdir(exist_ok=True)
BASE = "http://localhost:8080"


def run(command, timeout=90):
    result = subprocess.run(command, capture_output=True, text=True,
                            encoding="utf-8", errors="replace", timeout=timeout)
    return result.stdout.strip()


def write(name, text):
    (OUT / name).write_text(text.strip() + "\n", encoding="utf-8")
    print(f"{name}: {len(text)} bytes")


def curl(*args, timeout=60):
    return run(["curl.exe", "-s", *args], timeout=timeout)


write("compose_ps.txt", run([
    "docker", "compose", "ps", "--format",
    "table {{.Name}}\t{{.Service}}\t{{.Status}}\t{{.Ports}}"
]))

write("route_generic.txt", curl(
    "-X", "POST", f"{BASE}/api/predict",
    "-H", "Content-Type: application/json",
    "-d", '{"user_id":123,"amount":5000}'
))

write("route_canary.txt", curl(
    "-X", "POST", f"{BASE}/api/predict",
    "-H", "Content-Type: application/json",
    "-H", "X-User-Beta: true",
    "-d", '{"user_id":123,"amount":5000}'
))

write("route_regex.txt", curl(f"{BASE}/api/items/42"))

write("route_query.txt", curl(
    f"{BASE}/api/echo?version=v2&x=1",
    "-H", "Cookie: session=beta"
))

for _ in range(40):
    subprocess.run(["curl.exe", "-s", "-o", "NUL", "-X", "POST",
                    f"{BASE}/api/predict", "-H", "Content-Type: application/json",
                    "-d", '{"user_id":1}'], capture_output=True, timeout=15)

write("mirror_logs.txt", "\n".join(
    line for line in run(["docker", "logs", "--tail", "80", "l7-stub"]).splitlines()
    if "prod predict" in line or "mirror predict" in line
)[-4000:])

sql = ("select count(*) as total, "
       "count(*) filter (where mirrored) as mirrored, "
       "count(*) filter (where match_result is false) as mismatched, "
       "count(*) filter (where mirror_error is not null) as errors "
       "from request_log where created_at > now() - interval '10 minutes';")
write("db_mirror.txt", run([
    "docker", "exec", "l7-postgres", "psql", "-U", "ingress_user",
    "-d", "ingress_db", "-t", "-c", sql
]))

metrics = run(["curl.exe", "-s", f"{BASE}/actuator/prometheus"])
wanted = ("ingress_requests_total", "ingress_mirror_requests_total",
          "ingress_mirror_completed_total", "ingress_mirror_mismatch_total",
          "ingress_mirror_dropped_total", "ingress_mirror_queue_size",
          "ingress_mirror_inflight")
write("metrics.txt", "\n".join(
    line for line in metrics.splitlines()
    if line.startswith(wanted)
)[-4000:])

codes = []
for _ in range(4):
    codes.append(curl("-o", "NUL", "-w", "%{http_code}", f"{BASE}/api/limited"))
write("rate_limit.txt", " ".join(codes))

run(["docker", "stop", "l7-stub"], timeout=60)
time.sleep(1)
write("backend_down.txt", curl("-i", "--max-time", "8", "-X", "POST",
                               f"{BASE}/api/predict", "-H", "Content-Type: application/json",
                               "-d", "{}"))
run(["docker", "start", "l7-stub"], timeout=60)
for _ in range(30):
    health = curl(f"{BASE}/actuator/health")
    if '"UP"' in health:
        break
    time.sleep(1)
print("stub restored:", curl(f"{BASE}/actuator/health")[:80])
