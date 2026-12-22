# L7 Ingress Controller with Safe Traffic Mirroring

Прототип L7 ingress-контроллера на **Java 21 + Spring WebFlux/Netty** для безопасного
развертывания новых версий API и ML-моделей (энергетика, e-commerce, логистика, финтех):
продуктивный трафик идёт в стабильный backend, а его копия асинхронно зеркалируется в
тестовую среду. Основной ответ клиенту не ждёт
зеркалирования и не зависит от доступности shadow-backend.

> Это учебный/конкурсный прототип, а не production-замена Envoy/Nginx. Ограничения честно
> перечислены в конце README и в [REPORT.md](REPORT.md).

## Что реализовано

| Требование | Реализация |
|---|---|
| Парсинг HTTP | метод, path, query, headers, cookies, body с лимитом размера |
| Маршрутизация | exact (hash map), prefix (segment trie), regex (pre-compiled), header/query/cookie/method-условия, приоритеты |
| Прозрачный reverse proxy | метод, path, query, end-to-end заголовки, body, upstream-статус и тело ответа |
| Зеркалирование | настраиваемый `ratio`, отдельный bounded pool + очередь, timeout, at-most-once, drop-метрики, сравнение ответов |
| Конфигурация | внешний YAML, hot reload каждые 2 с, атомарная замена, last-known-good при ошибке, `${ENV:default}` |
| Наблюдаемость | Prometheus-гистограммы p50/p95/p99, RPS, error rate, mirror accepted/completed/dropped/mismatch, queue/in-flight, CPU/heap |
| Graceful degradation | timeout-ы, circuit breaker на backend, 503 + `Retry-After`, token-bucket rate limiting (429), fallback JSON |
| Тесты | unit + интеграционные: маршрутизация, проксирование, зеркалирование, таймаут, 404/429/503, сравнение ответов |
| Деплой | Dockerfile для каждого сервиса, полный `docker-compose` с Postgres, Prometheus и Grafana |

## Архитектура

```mermaid
flowchart LR
    C[Client] -->|HTTP| I[Ingress :8080]
    I -->|match route| R[RouteMatcher<br/>exact + trie + regex]
    I -->|proxy, timeout| P[Prod backend :8081]
    I -.->|bounded async queue| M[Mirror pool]
    M -->|shadow, timeout| S[Mirror backend :8081/mirror]
    I -->|async log queue| DB[(PostgreSQL :5432)]
    M -->|match result| DB
    I -->|/actuator/prometheus| PR[Prometheus :9090]
    PR --> G[Grafana :3001]
```

Последовательность обработки запроса:

1. `RouteMatcher` выбирает маршрут по path (exact → longest prefix → regex) и условиям
   header/query/cookie/method.
2. Проверяются token bucket маршрута и circuit breaker backend-а.
3. Тело читается с жёстким лимитом (`ingress.max-body-bytes`).
4. Запрос уходит в backend через общий pooled `WebClient` с timeout.
5. Клиенту возвращается исходный статус/тело; заголовки очищаются от hop-by-hop.
6. Запись лога ставится в bounded-очередь одного writer-потока (JDBC не блокирует event loop).
7. Если сэмплирование выбрало запрос, копия ставится в bounded mirror-очередь и
   обрабатывается отдельным pool-ом с собственным timeout.

## Быстрый старт

```bash
cp .env.example .env          # при необходимости поменяйте пароль
docker compose up -d --build
```

| Сервис | URL |
|---|---|
| Ingress | http://localhost:8080 |
| Stub (prod + mirror) | http://localhost:8081 |
| Prometheus | http://localhost:9090 |
| Grafana | http://localhost:3001 (admin / admin) |
| PostgreSQL | `localhost:5434`, db `ingress_db` |

Проверка:

```bash
curl -s -X POST http://localhost:8080/api/predict \
  -H 'Content-Type: application/json' \
  -d '{"user_id":123,"amount":5000}'

# canary по заголовку
curl -s -X POST http://localhost:8080/api/predict \
  -H 'Content-Type: application/json' -H 'X-User-Beta: true' \
  -d '{"user_id":123}'

# regex-маршрут
curl -s http://localhost:8080/api/items/42

# query + cookie
curl -s 'http://localhost:8080/api/echo?version=v2' -H 'Cookie: session=beta'

# rate limit: первые 2 запроса 200, затем 429
curl -i http://localhost:8080/api/limited
```

Метрики: `http://localhost:8080/actuator/prometheus`. Дашборд Grafana
`L7 Ingress Controller` подхватывается автоматически.

## Документы

- [REPORT.md](REPORT.md) — технический отчёт (13 страниц в PDF);
- [dist/Safe-Deploy-Gateway-Technical-Report.pdf](dist/Safe-Deploy-Gateway-Technical-Report.pdf);
- [presentation/Safe-Deploy-Gateway.pptx](presentation/Safe-Deploy-Gateway.pptx) — обновлённая презентация;
- [dist/Safe-Deploy-Gateway-Demo.mp4](dist/Safe-Deploy-Gateway-Demo.mp4) — демо-видео с живым голосом автора, 4:13;
- [dist/Safe-Deploy-Gateway-Demo-silent.mp4](dist/Safe-Deploy-Gateway-Demo-silent.mp4) — версия без звука для CapCut;
- [docs/DEMO.md](docs/DEMO.md) — сценарий демо-видео на 3–5 минут;
- [docs/CAPCUT_VOICEOVER.md](docs/CAPCUT_VOICEOVER.md) — текст, таймкоды и инструкция для CapCut;
- [docs/INTERVIEW_BRIEF.md](docs/INTERVIEW_BRIEF.md) — промпт-контекст для DeepSeek;
- [docs/INTERVIEW_CHEATSHEET.md](docs/INTERVIEW_CHEATSHEET.md) — короткая шпаргалка перед собеседованием;
- [docs/VOICEOVER.md](docs/VOICEOVER.md) — текст для записи живого голоса;
- [dist/voice-samples](dist/voice-samples) — сравнение gTTS / Piper / Windows SAPI;
- [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) — матрица соответствия условиям кейса.

## Конфигурация маршрутов

Канонический файл — [`config/routes.yaml`](config/routes.yaml); в Docker он монтируется в
`/app/config/routes.yaml`. Пример:

```yaml
defaults:
  backendTimeoutMs: 2000
  mirror:
    enabled: true
    ratio: 0.1
    url: http://stub:8081
    path: /mirror/predict
    timeoutMs: 1000
  rateLimit:
    rps: 0
    burst: 0

routes:
  - id: api-beta
    match:
      path:
        prefix: /api/predict
      headers:
        X-User-Beta: "true"
    backend:
      url: http://stub:8081
  - id: api-predict
    match:
      path:
        prefix: /api/predict
    backend:
      url: http://stub:8081
```

Поддерживаются:

- `path.exact`, `path.prefix`, `path.regex` (ровно один);
- `headers`, `query`, `cookies`, `methods` (все условия объединяются через AND);
- `priority` для разрешения ничьих;
- `backend.url`, `backend.timeoutMs`, `backend.stripPrefix`;
- `mirror.enabled`, `mirror.ratio`, `mirror.url`, `mirror.path`, `mirror.timeoutMs`;
- `rateLimit.rps`, `rateLimit.burst`.

Плейсхолдеры `${NAME:default}` разворачиваются из переменных окружения. Hot reload
перечитывает файл при изменении; при ошибке парсинга сохраняется предыдущая конфигурация.
Внутри jar classpath-ресурс неизменяем, поэтому для hot reload нужен внешний файл
(`ROUTES_FILE`).

## Зеркалирование: гарантии и ограничения

- `MirrorDispatcher.submit()` делает только решение о сэмплировании и `queue.offer()`; он
  не ждёт mirror backend.
- Работает отдельный fixed pool (`MIRROR_WORKERS`), очередь ограничена
  (`MIRROR_QUEUE_CAPACITY`). При переполнении запрос отбрасывается и считается в
  `ingress_mirror_dropped_total{reason="queue_full"}`.
- У каждого mirror-вызова свой timeout (`mirror.timeoutMs`); при таймауте/ошибке пишется
  `mirrorError`, а не `matchResult=false`.
- Гарантия доставки — **at-most-once**: повторных попыток нет.
- Зеркалирование делит CPU/сеть/БД с основным трафиком. При перегрузке bounded queue
  защищает основной путь, но не делает overhead нулевым.
- `matchResult` — сравнение JSON структур (порядок полей и пробелы не важны); при
  не-JSON — точное сравнение строк. 5xx mirror-ответ считается ошибкой, а не mismatch.

## Наблюдаемость

| Метрика | Смысл |
|---|---|
| `ingress_requests_total{route,method,status}` | все запросы |
| `ingress_request_duration_seconds` | гистограмма latency (p50/p95/p99) |
| `ingress_errors_total{route,reason}` | ошибки backend/timeout |
| `ingress_mirror_requests_total{route}` | принято в зеркалирование |
| `ingress_mirror_completed_total{route,status}` | завершено |
| `ingress_mirror_dropped_total{reason}` | `queue_full`, `timeout`, `error`, `mirror_5xx` |
| `ingress_mirror_mismatch_total{route}` | расхождения ответов |
| `ingress_mirror_bytes_total{route}` | объём зеркалированных ответов |
| `ingress_mirror_queue_size`, `ingress_mirror_inflight` | очередь и параллелизм |
| `ingress_rate_limited_total`, `ingress_circuit_open_total` | деградация |
| `process_cpu_usage`, `jvm_memory_used_bytes` | CPU/heap JVM |

RPS считается как `rate(ingress_requests_total[1m])` в Prometheus/Grafana.

## Тесты и сборка

Maven не обязателен локально: сборка и тесты воспроизводятся в контейнере.

```bash
docker run --rm -v "$PWD:/workspace" -w /workspace \
  maven:3.9-eclipse-temurin-21 mvn test
```

Или локально при установленном Maven:

```bash
mvn test
```

Покрыто: exact/prefix/regex/header/query/cookie/method-маршрутизация, приоритеты,
проксирование метода/path/query/заголовков/body, зеркалирование без блокировки клиента,
mirror timeout, 404, 429, 503, JSON-сравнение, token bucket, circuit breaker.

## Нагрузочные тесты

```bash
# Linux/macOS
RATE=200 DURATION=30s ./loadtest/run-loadtest.sh

# Windows
$env:RATE=200; $env:DURATION="30s"; .\loadtest\run-loadtest.ps1
```

Скрипт поднимает baseline (`MIRROR_ENABLED=false`) и эксперимент (`MIRROR_RATIO=0.1`),
запускает k6 и строит `loadtest/results/comparison.png`. Методика и ограничения —
в [loadtest/README.md](loadtest/README.md). Результаты и выводы — в [REPORT.md](REPORT.md).

## Структура

```text
common/                 модель конфигурации + RouteMatcher (trie/regex/условия)
ingress-service/        WebFlux proxy, mirror dispatcher, метрики, persistence
stub-service/           demo prod/mirror ML backend
config/routes.yaml      декларативные маршруты
observability/          Prometheus scrape + Grafana provisioning/dashboard
loadtest/               k6, Locust, сравнение и графики
```

## Ограничения прототипа

- Нет терминации TLS/HTTP/2/WebSocket — предполагается TLS на внешнем LB.
- Нет Kubernetes CRD/Ingress-контроллера: конфигурация файловая, hot reload файловый.
- Один инстанс ingress; горизонтальное масштабирование требует общей конфигурации
  (ConfigMap/etcd) и sticky/stateless модели.
- Persistence — best-effort: при переполнении очереди лог теряется (метрика есть).
- Нет маскирования PII перед зеркалированием; для реального финтеха/e-commerce это
  обязательный следующий шаг.
- Circuit breaker и rate limiter — собственные минимальные реализации, не Resilience4j.
- Абсолютные цифры нагрузки зависят от хоста; в отчёте указаны условия измерения.
