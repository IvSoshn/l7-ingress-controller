# Шпаргалка перед собеседованием

## Питч за 30 секунд

Safe-Deploy Gateway — прототип L7 ingress-контроллера на Java 21 / Spring WebFlux.
Принимает HTTP-запрос, маршрутизирует по path, заголовкам, query и cookies, проксирует в
стабильный backend, а заданный процент трафика асинхронно зеркалирует в тестовую версию.
Клиент не ждёт зеркало или БД. Есть hot reload YAML, Prometheus/Grafana, rate limiting,
circuit breaker и сравнение ответов prod/shadow с фиксацией mismatch.

## 7 цифр, которые надо помнить

| Что | Значение |
|---|---|
| Стек | Java 21, Spring Boot 3.4.1, WebFlux/Netty, PostgreSQL 16, Prometheus, Grafana |
| 200 req/s, 60 c | p99 9.23 мс baseline → 9.09 мс mirror 10% (−1.45%), 0 ошибок |
| 300 req/s, 30 c | p99 12.37 → 42.06 мс (+240%), p50/p95 почти без изменений, 0 ошибок |
| Зеркало 10% | 1 183 из 11 978 запросов (9.88%), 1 183 mismatch, 0 ошибок mirror |
| Лимиты | body 1 MB, mirror queue 1000, workers 4, mirror timeout 1000 мс, backend 2000 мс |
| Деградация | CB 5 ошибок / 10 с, demo rate limit 2 rps / burst 2 |
| Тесты | 24 теста (10 common + 14 ingress) |

## 5 фактов архитектуры

1. Hot path: `RouteMatcher` → rate limit → circuit breaker → pooled `WebClient` → ответ.
2. Cold path: bounded queue → writer-поток в PostgreSQL; bounded queue → mirror pool → compare.
3. Маршрутизация: exact hash map, prefix segment trie, pre-compiled regex, условия AND;
   приоритет exact → longest prefix → regex, порядок строк в YAML не важен.
4. Зеркало: sampling один раз на запрос, at-most-once, timeout, drop-метрики; mismatch и
   mirrorError — разные поля.
5. Hot reload: внешний YAML, `AtomicReference`, last-known-good, проверка раз в 2 с.

## 5 каверзных вопросов

**Почему на 300 req/s p99 вырос на 240%?**
Очередь зеркала пуста, mirror_error = 0 — это не переполнение. p50/p95 не изменились,
деградировал только хвост: JIT/GC, борьба за CPU с stub/Postgres/k6 на одном хосте и
короткий прогон 30 с. Это граница запаса прототипа, в отчёте не скрываю.

**Что если зеркало зависнет?**
Клиент уже получил ответ. Воркер упрётся в timeout 1000 мс, вырастет
`ingress_mirror_dropped_total{reason="timeout"}`, запишется `mirrorError`. Очередь bounded,
лишнее отбрасывается.

**Почему WebFlux, но JDBC?**
В hot path JDBC нет: `RequestLogWriter` — bounded queue + отдельный writer-поток. В
production заменил бы на R2DBC или Kafka.

**Почему не Envoy/Nginx?**
Они production-ready, но моя гипотеза — встроенный mismatch-анализ prod/shadow. В production
оставил бы Envoy на периферии, а comparison вынес в sidecar.

**Что было самым сложным?**
Переделать первую версию, которая мерила не то: ratio был захардкожен, JPA блокировал event
loop, Locust бил в `/api/test` без маршрута, а 404/503 возвращались как 200.

## Что честно назвать ограничением

- Нет TLS/HTTP2/WebSocket termination, Kubernetes CRD.
- Один инстанс: rate limiter и circuit breaker in-memory.
- Persistence best-effort: при переполнении очереди лог теряется.
- Нет PII-маскирования, numeric tolerance для float.
- Это прототип, не production-замена Envoy/Nginx.

## Команды для демо

```bash
docker compose up -d --build
curl -s -X POST localhost:8080/api/predict -H 'Content-Type: application/json' -d '{"user_id":1}'
curl -s -X POST localhost:8080/api/predict -H 'X-User-Beta: true' -H 'Content-Type: application/json' -d '{"user_id":1}'
curl -s localhost:8080/api/items/42
curl -s 'localhost:8080/api/echo?version=v2' -H 'Cookie: session=beta'
curl -s localhost:8080/actuator/prometheus
```
