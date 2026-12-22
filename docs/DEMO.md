# Demo script (3–5 minutes)

The rendered video is [../dist/Safe-Deploy-Gateway-Demo.mp4](../dist/Safe-Deploy-Gateway-Demo.mp4)
(4:13, author's live voiceover). A screen recording can follow this timeline. All commands assume the stack is already
up: `docker compose up -d --build`.

## 0:00–0:30 — Problem and architecture

Show `README.md` / `images/architecture.png`. Say: prod traffic goes to the stable model; a
copy is shadowed asynchronously; the client never waits for the shadow backend or the database.

## 0:30–1:00 — One-command start

```bash
docker compose ps
```

Show healthy `l7-ingress`, `l7-stub`, `l7-postgres`, `l7-prometheus`, `l7-grafana`.

## 1:00–1:50 — Content-based routing

```bash
# generic route
curl -s -X POST localhost:8080/api/predict -H 'Content-Type: application/json' -d '{"user_id":1}'

# header-based canary
curl -s -X POST localhost:8080/api/predict -H 'Content-Type: application/json' \
  -H 'X-User-Beta: true' -d '{"user_id":1}'

# regex route
curl -s localhost:8080/api/items/42

# query + cookie route
curl -s 'localhost:8080/api/echo?version=v2' -H 'Cookie: session=beta'

# unknown route -> 404 (not a fake 200)
curl -i localhost:8080/nope
```

Point out the different `model_version` for the canary and the `route` field echoed by the stub.

## 1:50–2:40 — Mirroring and mismatch

Send a burst and show logs:

```bash
for i in $(seq 1 50); do
  curl -s -o /dev/null -X POST localhost:8080/api/predict \
    -H 'Content-Type: application/json' -d '{"user_id":1}'
done
docker logs --tail 30 l7-stub | grep -E 'prod predict|mirror predict'
```

Show the DB:

```bash
docker exec l7-postgres psql -U ingress_user -d ingress_db -c \
  'select count(*) as total,
          count(*) filter (where mirrored) as mirrored,
          count(*) filter (where match_result is false) as mismatched,
          count(*) filter (where mirror_error is not null) as errors
     from request_log;'
```

Explain: `mirrored` ≈ ratio × total; `mismatched` is a real model difference;
`mirror_error` is a transport failure and is not counted as mismatch.

## 2:40–3:40 — Metrics and Grafana

Open `http://localhost:3001` (admin/admin), dashboard **L7 Ingress Controller**:
RPS, p50/p95/p99, mirror accepted/completed, drops, mismatch, queue/in-flight, CPU/heap.
Show raw Prometheus at `http://localhost:8080/actuator/prometheus` if needed.

## 3:40–4:20 — Graceful degradation

```bash
# rate limit: 2 req/s, burst 2 -> 429 after the burst
for i in $(seq 1 4); do curl -s -o /dev/null -w '%{http_code} ' localhost:8080/api/limited; done

# stop the backend and show 503 + Retry-After
docker stop l7-stub
curl -i -X POST localhost:8080/api/predict -H 'Content-Type: application/json' -d '{}'
docker start l7-stub
```

## 4:20–4:45 — Hot reload

Edit `config/routes.yaml` (mounted into the container), add a route, and show the log line
`Routes reloaded: N route(s)` within ~2 seconds. Remove the route and show `N-1`.

## 4:45–5:00 — Wrap-up

Mention the measured result: 200 req/s, 60 s, p99 9.23 ms baseline vs 9.09 ms with 10% mirror;
300 req/s stress exposed a tail-latency limit, documented in `REPORT.md`.
