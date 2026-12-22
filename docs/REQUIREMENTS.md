# Соответствие условиям кейса

| Требование кейса | Статус | Где смотреть |
|---|---|---|
| Парсинг HTTP: headers, path, query, cookies | ✅ | `ProxyService.handle`, `RequestInfo` |
| Маршрутизация exact | ✅ | `RouteMatcher` + hash map |
| Маршрутизация prefix | ✅ | segment trie `PrefixTrie`, boundary-safe |
| Маршрутизация regex | ✅ | pre-compiled `Pattern` в `CompiledRoute` |
| Маршрутизация по заголовкам | ✅ | `Match.headers`, canary `/api/predict` + `X-User-Beta` |
| Query/cookie/method-условия | ✅ | `Match.query`, `Match.cookies`, `RouteDefinition.methods` |
| Эффективная структура данных | ✅ | exact map + trie + отдельный regex-список; микробенчмарк в `RoutingCostTest` |
| Динамическая загрузка без перезапуска | ✅ | `RouteConfigLoader`, внешний YAML, `AtomicReference`, 2 с |
| Зеркалирование, настраиваемый % | ✅ | `mirror.ratio`, env `MIRROR_RATIO`, валидация 0..1 |
| Асинхронность, нулевое влияние на ответ | ✅ | bounded queue + fixed mirror pool; интеграционный тест с задержкой 700 мс |
| Обработка таймаутов зеркала | ✅ | `mirror.timeoutMs`, drop-метрика, отдельный `mirrorError` |
| Метрики latency/RPS/error/volume/drop | ✅ | `IngressMetrics`, гистограммы, счётчики, Prometheus |
| Логирование решений маршрутизации | ✅ | route id/status/latency в `request_log` и метриках |
| Экспорт Prometheus/Grafana | ✅ | `/actuator/prometheus`, `observability/` |
| Fallback | ✅ | JSON 503 + `Retry-After` |
| Rate limiting | ✅ | token bucket на маршрут, 429 |
| Обработка недоступности backend | ✅ | timeout + circuit breaker + 503 |
| Лимит ресурсов (body) | ✅ | `ingress.max-body-bytes`, 413 |
| Dockerfile | ✅ | `ingress-service/Dockerfile`, `stub-service/Dockerfile` |
| Docker Compose тестовой среды | ✅ | `docker-compose.yaml` (+ baseline override) |
| Конфигурационные примеры | ✅ | `config/routes.yaml`, `.env.example` |
| Нагрузочные тесты, A/B | ✅ | `loadtest/k6.js`, `run-loadtest.*`, `analyze.py` |
| Сравнение стратегий маршрутизации | ✅ | `RoutingCostTest` + §4.3 отчёта |
| Технический отчёт 10–15 страниц | ✅ | `REPORT.md`, `dist/Safe-Deploy-Gateway-Technical-Report.pdf` (13 стр.) |
| Демо-видео 3–5 минут | ✅ 4:13, живой голос автора | `dist/Safe-Deploy-Gateway-Demo.mp4`, `docs/DEMO.md` |
| TLS/HTTP2/WebSocket | ❌ вне scope прототипа | ограничения в `REPORT.md` §12 |
| Kubernetes CRD | ❌ roadmap | `REPORT.md` §11 |

## Что важно сказать жюри

- Это **прототип**, а не production-замена Envoy/Nginx; сильная сторона — mismatch-анализ
  prod/shadow и безопасное разведение трафика.
- Цифры получены на конкретном стенде (i5-12450H, Docker Desktop, k6 на том же хосте);
  абсолютные значения не являются capacity planning.
- На 200 req/s p99 overhead в пределах шума; на 300 req/s хвост деградирует — это
  зафиксировано, а не спрятано.
- Ограничения (PII, TLS, распределённая конфигурация) перечислены явно.
