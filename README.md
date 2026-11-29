# L7 Ingress Controller with Traffic Mirroring

Высокопроизводительный L7 Ingress Controller на базе Java 27 и Spring WebFlux, предназначенный для безопасного тестирования новых версий API и ML-моделей на реальном трафике без риска для пользователей.

## 🎯 Ключевые возможности (Features)

- **Динамическая маршрутизация (L7):** Поддержка маршрутов на основе префикса, точного совпадения пути (exact/prefix), а также **маршрутизация по HTTP-заголовкам** (Header-based routing) для организации Canary Releases.
- **Hot Reload:** Обновление правил маршрутизации "на лету" каждые 5 секунд без перезапуска приложения.
- **Асинхронное зеркалирование трафика (Traffic Shadowing):** Копирование заданного процента (ratio) реального трафика в тестовую среду. Работает в отдельных виртуальных потоках (Java 21+), не блокируя основной ответ клиенту.
- **Сравнение ответов (Mismatch Analysis):** Автоматическое сравнение ответов от продуктивной и тестовой среды. Результат сохраняется в БД (флаг `is_match`), что позволяет выявлять расхождения в поведении новых ML-моделей.
- **Graceful Degradation:** Обработка недоступности бэкенда с возвратом понятного JSON-ответа (Fallback) вместо ошибки 500.
- **Data-Driven Monitoring:** Сбор метрик (RPS, количество запросов, объем зеркалирования) и экспорт в Prometheus через Spring Actuator.
- **Логирование в БД:** Сохранение всех входящих запросов и ответов в PostgreSQL через Spring Data JPA.

## 🏗️ Архитектура

Проект состоит из двух основных микросервисов:
1. **`ingress-service`** (порт 8080) — принимает трафик, маршрутизирует, асинхронно зеркалирует, сравнивает ответы, собирает метрики и пишет в БД.
2. **`stub-service`** (порт 8081) — имитация продуктивной и тестовой ML-модели (принимает `/api/predict` и `/mirror/predict`).

## 🚀 Быстрый старт (Quick Start)

### Требования
- Docker & Docker Compose
- Java 21+ (JDK 27 рекомендуется)
- Maven

### 1. Запуск Базы Данных
В корне проекта выполните:
```bash
docker-compose up -d
```

*(PostgreSQL будет доступен на порту 5433, чтобы не конфликтовать с локальным Postgres на компьютере)*

### 2. Запуск сервисов
В IntelliJ IDEA запустите `StubApplication` и `IngressApplication`.

### 3. Проверка работы
Отправьте POST-запрос (имитация запроса к ML-модели) через curl.exe (для Windows):
```powershell
curl.exe -X POST http://localhost:8080/api/predict -H "Content-Type: application/json" -d '{"user_id": 123, "amount": 5000}'
```
Ожидаемый ответ: {"model_version": "v1", "prediction": "success", "probability": 0.85}
(В логах StubApplication будет видно, что запрос также был асинхронно зеркалирован в тестовую среду — появится строка MIRROR ML Model).

#### 📊 Мониторинг и Нагрузочные тесты
- Метрики Prometheus: http://localhost:8080/actuator/prometheus (ingress_requests_total и ingress_mirror_total)
- Нагрузочные тесты: В папке loadtest/ находится скрипт для Locust. Запуск:
```bash
cd loadtest
locust -f locustfile.py --host=http://localhost:8080
```

#### 📂 Конфигурация
- Настройки зеркалирования (процент трафика) находятся в ingress-service/src/main/resources/application.yml (параметр mirror.ratio).
- Правила маршрутизации находятся в ingress-service/src/main/resources/routes.yaml.

#### 🛠️ Стек технологий
- Java 21/27 (Virtual Threads)
- Spring Boot 3.4.1 (WebFlux, Data JPA, Actuator)
- PostgreSQL 16
- Docker & Docker Compose
- Locust (Python) для нагрузочного тестирования