# Технический отчёт: L7 Ingress Controller с безопасным зеркалированием трафика

**Проект:** Safe-Deploy Gateway — L7 Ingress Controller для безопасного внедрения ML-моделей<br>
**Автор:** Сошников Иван, ВГУ<br>
**Репозиторий:** https://github.com/IvSoshn/l7-ingress-controller<br>
**Версия:** 1.0.0 (Java 21, Spring Boot 3.4.1, WebFlux/Netty)

---

## Аннотация

Отчёт описывает прототип L7 ingress-контроллера, который маршрутизирует HTTP-запросы по
содержимому (path, query, заголовки, cookies, метод) и асинхронно зеркалирует заданную долю
трафика в тестовый backend. Основной ответ клиенту формируется product-средой и не ждёт
зеркалирования. В работе приведены архитектура, гарантии асинхронности, обработка ошибок и
таймаутов, подсистема метрик, результаты воспроизводимых нагрузочных тестов и ограничения
прототипа.

Ключевой результат: на сценарии 200 req/s в течение 60 с p99 latency составила **9.23 мс без
зеркалирования** и **9.09 мс с зеркалированием 10% трафика** (разница в пределах шума,
относительное изменение −1.45%). На форсированном сценарии 300 req/s / 30 с p99 выросла с
12.37 до 42.06 мс — это показывает границу запаса прототипа и вынесено в раздел ограничений,
а не замалчивается.

---

## 1. Проблема и цель

При обновлении ML-моделей, API и микросервисов в энергетике (прогноз нагрузки, диагностика
оборудования), e-commerce, логистике и финтехе есть фундаментальный конфликт: новые версии
нужно проверять на реальном трафике, но ошибка в новой версии не должна влиять на
пользователя. Синтетические тесты и staging не
воспроизводят реальные распределения запросов, пиковые нагрузки и «грязные» данные.

Traffic mirroring (shadowing) решает конфликт так:

1. реальный запрос обслуживается стабильной версией;
2. его копия отправляется в тестовую версию;
3. ответы сравниваются, расхождения сохраняются;
4. клиент получает ответ стабильной версии, даже если тестовая версия упала.

**Цель проекта** — разработать прототип L7 ingress-контроллера, который:

- маршрутизирует запросы по содержимому HTTP;
- зеркалирует настраиваемый процент трафика асинхронно и безопасно;
- поддерживает декларативную конфигурацию с горячей перезагрузкой;
- экспортирует метрики латентности, RPS, ошибок и зеркалирования в Prometheus;
- деградирует предсказуемо: таймауты, circuit breaker, rate limiting, корректные статусы;
- проверяется нагрузочными тестами и тестами на детерминированное поведение.

---

## 2. Архитектура

![Архитектура](images/architecture.png)

Система состоит из трёх модулей Maven и инфраструктурного контура:

| Компонент | Назначение |
|---|---|
| `common` | модель YAML-конфигурации и `RouteMatcher`: exact-map, segment trie, pre-compiled regex, условия header/query/cookie/method |
| `ingress-service` | WebFlux/Netty reverse proxy, mirror dispatcher, rate limiter, circuit breaker, метрики, асинхронная запись логов |
| `stub-service` | демонстрационный prod-backend (`/api/predict`) и shadow-backend (`/mirror/predict`) |
| PostgreSQL | журнал запросов и результатов сравнения |
| Prometheus + Grafana | сбор и визуализация метрик |

Принципиальное разделение: **hot path** (маршрутизация и проксирование) не содержит
блокирующих операций; **cold path** (запись в БД, зеркалирование) вынесен в отдельные
bounded-очереди и пулы. Это не «асинхронность на словах»: в коде нет `repository.save()` или
`WebClient.block()` на event loop.

---

## 3. Последовательность обработки запроса

1. `ProxyController` принимает любой метод и путь, кроме `/actuator/**` (actuator имеет более
   высокий приоритет).
2. `ProxyService` извлекает method, path, query, headers, cookies и тело с лимитом
   `ingress.max-body-bytes`.
3. `RouteMatcher.match()` выбирает маршрут.
4. `RateLimiterRegistry` проверяет token bucket маршрута; при превышении — `429` и
   `Retry-After: 1`.
5. `CircuitBreakerRegistry` проверяет состояние backend-а; при открытом breaker — `503` без
   обращения к backend.
6. Запрос уходит через общий pooled `WebClient` с per-route timeout.
7. Ответ backend-а (статус, заголовки, тело) возвращается клиенту без искажения.
8. Запись лога ставится в bounded-очередь; отдельный writer-поток сохраняет её в PostgreSQL.
9. Если сэмплирование выбрало запрос, `MirrorTask` ставится в bounded-очередь mirror-пула.
10. Mirror-воркер отправляет копию с собственным timeout и сравнивает ответы; результат
    асинхронно обновляет запись в БД.

Важно: шаги 8–10 не влияют на момент возврата ответа клиенту. При переполнении очередей
запись/зеркало отбрасываются и инкрементируют метрику; исключение не пробрасывается в
основной поток.

---

## 4. Маршрутизация по содержимому

### 4.1 Поддерживаемые условия

```yaml
- id: api-beta
  match:
    path:
      prefix: /api/predict
    headers:
      X-User-Beta: "true"
    query:
      version: v2
    cookies:
      session: beta
    methods: [POST]
  backend:
    url: http://stub:8081
    timeoutMs: 2000
```

- `path.exact` — хэш-таблица, O(1);
- `path.prefix` — trie по сегментам пути, O(число сегментов), с проверкой границы сегмента:
  `/api/predict` матчит `/api/predict/42`, но не `/api/predictXYZ`;
- `path.regex` — `Pattern` компилируется один раз при загрузке конфигурации, матчинг по всему
  path;
- `headers`, `query`, `cookies`, `methods` — условия AND; имена заголовков
  регистронезависимы, значения — регистрозависимы;
- `priority` — разрешение ничьих.

### 4.2 Приоритет

Приоритет выбора: **exact → longest prefix → regex**. Дополнительные условия повышают
специфичность: маршрут с `X-User-Beta` выигрывает у generic-маршрута с тем же prefix. Это
устраняет зависимость от порядка строк в YAML — ошибку, которая была в первой версии
прототипа.

### 4.3 Стоимость поиска

Индикативный микробенчмарк (100 prefix-маршрутов, 1 exact, 1 regex; 1 млн итераций, best of
3, один поток, JDK 21):

| Стратегия | ns/op |
|---|---:|
| exact | 315.9 |
| prefix trie | 375.5 |
| regex (один шаблон) | 252.3 |

Числа не являются JMH-результатом: они включают аллокацию `Optional`/`RouteMatch` и зависят
от JIT. Они показывают порядок величины — сотни наносекунд, то есть на фоне сетевого
round-trip (единицы миллисекунд) маршрутизация не является узким местом. Для сравнения,
линейный перебор 100 regex-маршрутов на каждый запрос был бы заметно дороже; поэтому regex
вынесены в отдельный список, а prefix — в trie.

---

## 5. Зеркалирование трафика

### 5.1 Гарантии асинхронности

`MirrorDispatcher` устроен так:

- решение о сэмплировании принимается один раз на запрос
  (`ThreadLocalRandom.nextDouble() < ratio`);
- `submit()` выполняет только `queue.offer()` в `ArrayBlockingQueue`; он не ждёт backend;
- работу выполняет отдельный fixed pool (`MIRROR_WORKERS`, по умолчанию 4);
- очередь ограничена (`MIRROR_QUEUE_CAPACITY`, по умолчанию 1000);
- при переполнении — `RejectedExecutionException` перехватывается, инкрементируется
  `ingress_mirror_dropped_total{reason="queue_full"}`, основной запрос не страдает;
- у каждого mirror-вызова свой timeout (`mirror.timeoutMs`);
- доставка **at-most-once**: повторных попыток нет, потерянный shadow-запрос не влияет на
  prod.

Сравнение выполняется после получения ответа: точное совпадение строк или структурное
сравнение JSON (порядок полей и пробелы не важны). 5xx mirror-ответ считается ошибкой
(`mirror_5xx`), а не расхождением моделей. Это separates mismatch от transport failure —
важное отличие от первой версии, где `is_match=false` писался и при mismatch, и при ошибке.

### 5.2 Конфигурация

```yaml
defaults:
  mirror:
    enabled: true
    ratio: 0.1
    url: http://stub:8081
    path: /mirror/predict
    timeoutMs: 1000
```

`ratio` валидируется в диапазоне 0..1. Глобальные `MIRROR_ENABLED`/`MIRROR_RATIO` позволяют
переключать baseline и эксперимент без изменения YAML.

### 5.3 Что именно не блокируется

- Тело запроса копируется в `byte[]` до постановки в очередь; основной запрос владеет своим
  буфером независимо.
- Mirror-воркер работает в отдельном пуле, а не на Netty event loop.
- Запись результата в БД идёт через `RequestLogWriter` — bounded queue + один writer-поток.
- При таймауте/ошибке зеркала клиент уже получил ответ; ошибка только логируется и
  учитывается в метриках.

### 5.4 Ограничения

- Зеркалирование делит CPU, сеть и БД с prod-трафиком. Bounded queue защищает основной путь от
  неограниченного роста, но не делает overhead нулевым.
- Один инстанс ingress не имеет глобального координатора; при горизонтальном
  масштабировании каждый инстанс сэмплирует независимо.
- Нет маскирования PII: в реальном финтехе перед shadow-копией нужна редактирование
  чувствительных полей.
- Нет дедупликации/идемпотентности для shadow-запросов; для ML-инференса это обычно
  допустимо, для side-effecting API — нет.

---

## 6. Конфигурация и hot reload

Канонический файл — `config/routes.yaml`, монтируется в контейнер. `RouteConfigLoader`:

- читает внешний файл (или `classpath:` fallback для dev);
- разворашивает `${ENV:default}` до парсинга YAML;
- перечитывает файл при изменении (`RELOAD_INTERVAL_MS`, по умолчанию 2000 мс);
- компилирует новый `RouteMatcher` и атомарно подменяет `AtomicReference`;
- при ошибке парсинга/валидации сохраняет previous last-known-good и инкрементирует
  `ingress_config_reload_total{result="failure"}`.

Проверка вручную: добавление маршрута в смонтированный файл привело к логу
`Routes reloaded: 8 route(s)` через ≤5 с; удаление — к `7 route(s)`. In-flight запросы не
ломаются, потому что каждый запрос уже держит ссылку на immutable `CompiledRoute`.

Ограничение: hot reload работает для внешнего файла; classpath-ресурс внутри jar
неизменяем, поэтому в production нужно монтировать ConfigMap/volume.

---

## 7. Наблюдаемость и graceful degradation

### 7.1 Метрики

| Метрика | Тип | Смысл |
|---|---|---|
| `ingress_requests_total{route,method,status}` | counter | все запросы |
| `ingress_request_duration_seconds` | histogram | latency, p50/p95/p99 |
| `ingress_errors_total{route,reason}` | counter | timeout/connect/backend error |
| `ingress_mirror_requests_total{route}` | counter | принято в зеркало |
| `ingress_mirror_completed_total{route,status}` | counter | завершено |
| `ingress_mirror_dropped_total{reason}` | counter | queue_full/timeout/error/mirror_5xx |
| `ingress_mirror_mismatch_total{route}` | counter | расхождения |
| `ingress_mirror_bytes_total{route}` | counter | объём shadow-ответов |
| `ingress_mirror_queue_size`, `ingress_mirror_inflight` | gauge | очередь/параллелизм |
| `ingress_rate_limited_total`, `ingress_circuit_open_total` | counter | деградация |
| `process_cpu_usage`, `jvm_memory_used_bytes` | gauge | CPU/heap |

RPS вычисляется как `rate(ingress_requests_total[1m])`. Prometheus scrape-конфиг и Grafana
dashboard лежат в `observability/`; дашборд провижинится автоматически.

### 7.2 Деградация

- **Таймауты**: main, mirror и fallback имеют явные timeout-ы; зависший backend не держит
  клиента бесконечно.
- **Circuit breaker**: после N последовательных ошибок backend открывается на T мс; запросы
  получают быстрый `503` без нагрузки на упавший backend. Через T мс пропускается один probe.
- **Rate limiting**: token bucket на маршрут (`rps`, `burst`), ответ `429` + `Retry-After`.
- **Fallback**: JSON `503` с `requestId`, без self-HTTP-вызова (в первой версии ingress звал
  сам себя, что могло зависнуть при перегрузке).
- **Лимит тела**: `413` при превышении `ingress.max-body-bytes`.
- **Корректные статусы**: 404 для неизвестного маршрута, 429, 503, 413; ошибки больше не
  маскируются под `200`, поэтому нагрузочный тест видит реальные отказы.

---

## 8. Методология нагрузочного тестирования

### 8.1 Стенд

| Параметр | Значение |
|---|---|
| Хост | Windows 10 26H2, Intel Core i5-12450H (8C/12T), 16 ГБ RAM |
| Контейнеры | Docker Desktop 4.100.1, Linux engine 29.9.3 |
| Ingress | Java 21 (Eclipse Temurin), Spring Boot 3.4.1, WebFlux/Netty |
| Backend | `stub-service`, Spring MVC/Tomcat, константный JSON |
| БД | PostgreSQL 16, один контейнер |
| Генератор | k6 v2.4.0 в контейнере, constant-arrival-rate |
| Сеть | Docker bridge; генератор на том же хосте |

### 8.2 Сценарии

- **baseline**: `MIRROR_ENABLED=false`, `MIRROR_RATIO=0`;
- **mirror 10%**: `MIRROR_ENABLED=true`, `MIRROR_RATIO=0.1`;
- нагрузка: `POST /api/predict`, JSON ~200 байт;
- 200 req/s × 60 с — основной steady-state сценарий;
- 300 req/s × 30 с — форсированный сценарий для поиска границы запаса.

Каждый сценарий запускался после `docker compose up -d`, healthcheck и 10-секундной паузы.
Ingress пересоздавался между baseline и экспериментом, чтобы единственным изменением было
включение зеркалирования. Генератор и стек находятся на одном хосте — это допустимо для
относительного A/B, но не для абсолютной ёмкости.

### 8.3 Команды

```bash
docker compose -f docker-compose.yaml -f docker-compose.baseline.yaml up -d
docker run --rm -e BASE_URL=http://host.docker.internal:8080 \
  -e RATE=200 -e DURATION=60s \
  -v "$PWD/loadtest:/scripts" -v "$PWD/loadtest/results:/results" \
  grafana/k6 run --summary-export /results/baseline-200.json /scripts/k6.js

docker compose -f docker-compose.yaml up -d
docker run --rm ... --summary-export /results/mirror-200.json ...
python loadtest/analyze.py loadtest/results/baseline-200.json loadtest/results/mirror-200.json
```

### 8.4 Что измеряется

- k6 `http_req_duration` — latency, наблюдаемая клиентом;
- `http_req_failed` — доля не-2xx/сетевых ошибок;
- Prometheus `ingress_request_duration_seconds` — серверная гистограмма;
- `ingress_mirror_*` — принято/завершено/отброшено/расхождения;
- `process_cpu_usage`, `jvm_memory_used_bytes` — ресурсы ingress.

---

## 9. Результаты

### 9.1 Основной сценарий: 200 req/s, 60 с

| Метрика | baseline | mirror 10% | Δ |
|---|---:|---:|---:|
| Запросов | 11 966 | 11 978 | +0.10% |
| RPS | 199.42 | 199.63 | +0.10% |
| p50, мс | 3.58 | 3.50 | −2.17% |
| p95, мс | 6.01 | 5.99 | −0.33% |
| p99, мс | 9.23 | 9.09 | −1.45% |
| max, мс | 470.66 | 332.34 | −29.39% |
| HTTP failures | 0.00% | 0.00% | 0 |
| k6 dropped iterations (клиентские) | 35 | 22 | — |
| Зеркалировано | — | 1 183 (9.88%) | — |
| Mismatch | — | 1 183 | — |
| Mirror errors/drops | — | 0 | — |

**Вывод:** на steady-state 200 req/s зеркалирование 10% не увеличило p99; разница −1.45%
находится в пределах шума. Целевой overhead <5% по p99 для этого сценария выполняется.
Абсолютные значения p99 (≈9 мс) включают сеть Docker bridge, stub и ingress.

![Latency, RPS and overhead](images/loadtest-comparison.png)

### 9.2 Форсированный сценарий: 300 req/s, 30 с

| Метрика | baseline | mirror 10% | Δ |
|---|---:|---:|---:|
| Запросов | 9 001 | 8 957 | −0.49% |
| RPS | 299.99 | 298.53 | −0.49% |
| p50, мс | 3.79 | 3.59 | −5.28% |
| p95, мс | 7.78 | 7.53 | −3.21% |
| p99, мс | 12.37 | 42.06 | +240.11% |
| max, мс | 56.36 | 419.83 | +644.84% |
| HTTP failures | 0.00% | 0.00% | 0 |
| k6 dropped iterations | 0 | 44 | — |

**Интерпретация.** p50 и p95 не ухудшились; деградировал только хвост. Это не переполнение
mirror-очереди: после прогона `ingress_mirror_inflight` = 0, очередь пуста, `mirror_error`
в БД = 0; переполнение не наблюдалось. Наиболее вероятные причины — JIT/GC-паузы, борьба за CPU между
ingress, stub, PostgreSQL и k6 на одном 8-ядерном хосте, а также короткая длительность
прогона (30 с). Практический вывод: при 300 req/s запас прототипа близок к исчерпанию;
для production нужен отдельный load-generator, прогрев, реплики и тюнинг GC/пулов.

![Latency percentiles, throughput and overhead at 300 req/s](images/loadtest-comparison-300.png)

### 9.3 Потери и ошибки (drop rate)

![Drops and errors: 200 vs 300 req/s](images/loadtest-drops.png)

| Сценарий | HTTP failures | Mirror errors/drops | k6 dropped iterations (клиент) |
|---|---:|---:|---:|
| 200 req/s, 60 с, baseline | 0.00% | — | 35 |
| 200 req/s, 60 с, mirror 10% | 0.00% | 0 | 22 |
| 300 req/s, 30 с, baseline | 0.00% | — | 0 |
| 300 req/s, 30 с, mirror 10% | 0.00% | 0 | 44 |

**Важно различать:** `k6 dropped iterations` — это клиентские пропуски генератора
(constant-arrival-rate не успел запустить запланированную итерацию); они не являются
отказами ingress. Серверные потери зеркала (`ingress_mirror_dropped_total{reason}` по
`queue_full`/`timeout`/`error`/`mirror_5xx`) в обоих сценариях равны нулю, как и
`ingress_errors_total`; после прогонов очередь и in-flight равны нулю. Поэтому server-side
drop rate = 0.00%, а график k6 dropped iterations показывает запас/качество работы самого
генератора на общем хосте, а не деградацию ingress.

### 9.4 Ресурсы

![CPU, heap and RPS](images/loadtest-resources.png)

За время mirror-прогона (Prometheus, шаг 5 с): `process_cpu_usage` max ≈ 0.181 ядра,
heap max ≈ 107 МиБ (JVM heap used, не RSS контейнера). Очередь mirror и in-flight после
прогона — 0; потерь и ошибок нет. Память не растёт бесконечно: bounded-очереди и отсутствие
накопления задач подтверждаются графиком.

### 9.5 Сравнение стратегий маршрутизации

Микробенчмарк из §4.3 показывает, что exact/prefix/regex находятся в одной нише сотен
наносекунд. Для реального профиля с 100 маршрутами это <1% от p99, поэтому выбор стратегии
не влияет на latency; сложность важнее для масштабирования числа маршрутов. Prefix-trie
даёт O(сегментов) вместо O(N); regex-список остаётся O(R_regex), поэтому в production
регулярные выражения стоит держать в ограниченном количестве и компилировать заранее.

---

## 10. Обсуждение и компромиссы

### 10.1 Почему не Envoy/Nginx сразу

| Критерий | Прототип | Envoy | Nginx | Traefik |
|---|---|---|---|---|
| Готовность к prod | нет | да | да | да |
| Гибкая кастомизация сравнения ML-ответов | да | сложно | сложно | средне |
| Время до рабочего прототипа | часы | дни | дни | дни |
| Горячая перезагрузка | файл + 2 с | xDS | reload | providers |
| Зеркалирование | встроено | `request_mirror_policy` | `mirror` | нет из коробки |
| Метрики p99 | да | да | да | да |

Прототип нужен не чтобы заменить Envoy, а чтобы проверить продуктовую гипотезу: сравнение
prod/shadow ответов и автоматический mismatch-анализ. В production разумная эволюция —
оставить Envoy/Nginx на периферии, а comparison-логику вынести в отдельный sidecar/сервис.

### 10.2 Цена зеркалирования

Даже при 10% зеркалировании происходит:

- +10% запросов к shadow-backend (сеть, CPU, БД тестовой модели);
- +10% записей mismatch в PostgreSQL;
- +10% JSON-парсинга для сравнения;
- дополнительная нагрузка на GC из-за копий тел.

Bounded queue и отдельный pool не устраняют эту цену, а не дают ей превратиться в
неконтролируемую. Именно поэтому в отчёте есть и успешный 200 req/s, и деградировавший
300 req/s: читатель видит границу, а не только красивую цифру.

### 10.3 Что было исправлено относительно первой версии

| Проблема первой версии | Исправление |
|---|---|
| `mirror.ratio` не читался, ratio = 0.1 в коде | `ratio` из YAML, валидация 0..1, env override |
| Зеркалирование без timeout | per-call timeout + drop-метрика |
| `@Async` без bounded queue | fixed pool + `ArrayBlockingQueue` + reject policy |
| JPA `save()` на Netty event loop | bounded queue + один writer-поток |
| `WebClient` создавался на каждый запрос | один pooled `WebClient` |
| Hot reload из classpath | внешний файл + `AtomicReference` |
| 404/503 возвращались как 200 | корректные HTTP-статусы |
| Fallback звал сам себя по HTTP | локальный JSON 503 |
| Только 3 счётчика | гистограммы, RPS, errors, mirror drop/mismatch, CPU/heap |
| Нет regex/trie | pre-compiled regex + segment trie |
| Нет Dockerfile/полного compose | Dockerfile на сервис + compose с Postgres/Prometheus/Grafana |
| Locust бил в `/api/test` без маршрута | k6/Locust бьют в `/api/predict`, проверяют JSON и статус |
| Stub возвращал одинаковый ответ | shadow v2-beta отличается, mismatch реально обнаруживается |

---

## 11. Рекомендации по production-эксплуатации

1. **Разделить плоскости.** Ingress и load-generator — на разных хостах; иначе p99 измеряет
   борьбу за CPU, а не систему.
2. **Горизонтальное масштабирование.** Несколько ingress-реплик за L4 LB; конфигурация — из
   ConfigMap/etcd с версионированием; сэмплирование — с общим seed/координатором, если нужна
   согласованная доля.
3. **Persistence.** Заменить best-effort writer на Kafka/очередь с ретеншеном; батчить
   вставки; хранить не полные тела, а хэши/фичи; настроить TTL и PII-маскирование.
4. **Зеркалирование.** Ограничить `queue_capacity` и `workers` по CPU; включить backpressure
   на уровне ratio; для side-effecting API — идемпотентные ключи или запрет зеркалирования.
5. **Наблюдаемость.** Алерты на `ingress_mirror_dropped_total > 0`, `p99 > SLO`,
   `circuit_open`, `persistence_dropped`; отдельные SLO для prod и shadow.
6. **Безопасность.** TLS на внешнем LB, mTLS до backend, аутентификация actuator,
   network policies, запрет SSRF через строгую валидацию backend URL, маскирование
   `Authorization`/`Cookie` перед shadow-копией.
7. **Тестирование.** JMH для маршрутизатора, chaos-тесты на падение shadow, длительные
   soak-тесты (часы), проверка GC-логов и heap dump под нагрузкой.
8. **Эволюция.** Kubernetes CRD + controller, поддержка HTTP/2/WebSocket, TLS termination,
   интеграция с Service Mesh (Envoy) для периферии.

---

## 12. Ограничения и безопасность

- Нет TLS/HTTP/2/WebSocket termination; предполагается внешний LB.
- Нет Kubernetes CRD: конфигурация файловая.
- Один инстанс; нет распределённого rate limiting/circuit breaker.
- Persistence best-effort: при переполнении очереди лог теряется (метрика есть).
- Нет PII-маскирования и retention policy.
- В demo-compose Grafana открыта анонимному Viewer только для записи демо; в production это
  нужно отключить.
- Circuit breaker и rate limiter — собственные минимальные реализации, не Resilience4j.
- Сравнение ответов не учитывает числовую толерантность для float; для ML-метрик нужно
  добавить `epsilon`/JSON-path правила.
- Абсолютные цифры нагрузки зависят от хоста и не являются capacity planning.

---

## 13. Воспроизводимость

```bash
git clone https://github.com/IvSoshn/l7-ingress-controller
cd l7-ingress-controller
docker compose up -d --build

# smoke
curl -s -X POST http://localhost:8080/api/predict \
  -H 'Content-Type: application/json' -d '{"user_id":123}'

# tests
docker run --rm -v "$PWD:/workspace" -w /workspace \
  maven:3.9-eclipse-temurin-21 mvn test

# A/B load test (the 200 req/s / 60 s committed run used SUFFIX=-200)
SUFFIX=-200 RATE=200 DURATION=60s ./loadtest/run-loadtest.sh
# default (no SUFFIX) writes baseline.json / mirror.json — the 300 req/s / 30 s run
python loadtest/analyze.py loadtest/results/baseline-200.json loadtest/results/mirror-200.json
python loadtest/drop_report.py
```

Артефакты: сырые сводки k6 — `loadtest/results/*.json`; графики в репозитории —
`images/loadtest-comparison.png` (200 req/s), `images/loadtest-comparison-300.png`
(300 req/s), `images/loadtest-drops.png` (drop rate), `images/loadtest-resources.png`
(CPU/heap/RPS), `images/architecture.png`; демо-видео `dist/Safe-Deploy-Gateway-Demo.mp4`
(4:13, живой голос автора). Графики пересобираются `loadtest/analyze.py`,
`loadtest/drop_report.py` и `loadtest/prometheus_report.py`; `loadtest/results/comparison.png`
и `resources.png` — локальные результаты запуска и в git не входят.

---

## 14. Заключение

Прототип реализует полный контур L7 ingress-контроллера: content-based routing, прозрачное
проксирование, безопасное асинхронное зеркалирование, hot reload, метрики и деградацию.
Ключевые инженерные решения — immutable compiled routes, segment trie + pre-compiled regex,
bounded mirror pool, вынос JDBC из event loop, корректные HTTP-статусы и наблюдаемость.

На воспроизводимом steady-state сценарии 200 req/s зеркалирование 10% не ухудшило p99
(9.23 → 9.09 мс, в пределах шума). На 300 req/s проявилась граница запаса: p99 вырос до
42 мс, что честно зафиксировано как ограничение и основание для capacity planning.
Дальнейшие шаги — Kubernetes CRD, распределённая конфигурация, PII-маскирование, числовая
толерантность сравнения и production-наблюдаемость.

---

## Ссылки

1. RFC 9110/9112 — HTTP Semantics / HTTP/1.1.
2. RFC 7540/9113 — HTTP/2.
3. Kubernetes Ingress API — https://kubernetes.io/docs/concepts/services-networking/ingress/.
4. Envoy request mirroring policy — https://www.envoyproxy.io/docs/envoy/latest/api-v3/config/route/v3/route_components.proto.
5. Nginx `mirror` module — https://nginx.org/en/docs/http/ngx_http_mirror_module.html.
6. Spring WebFlux / Reactor Netty reference.
7. Micrometer / Prometheus naming conventions.
8. k6 documentation — https://k6.io/docs/.
