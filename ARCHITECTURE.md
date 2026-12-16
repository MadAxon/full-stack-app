# ARCHITECTURE.md — Архитектура системы Personal Finance

Единый канонический документ системной архитектуры, границ модулей и ключевых архитектурных решений (ADR) для full-stack приложения учёта личных финансов.  
Детальные контракты БД, REST API, CSV-импорта и экранов зафиксированы в [`README.md`](./README.md) и [`specs/`](./specs/).

---

## 1. Контейнерная архитектура (Container Diagram)

```mermaid
flowchart LR
    user["Пользователь"]

    subgraph android["Android-клиент (Kotlin, minSdk 26)"]
        ui["Jetpack Compose + Material 3\n(Feature ViewModels / StateFlow)"]
        di["Koin DI"]
        prefs["DataStore Preferences\n(serverUrl, authToken, currentUser)"]
        net["Ktor Client + OkHttp\n(kotlinx.serialization, BigDecimal)"]
        ui --> net
        ui --> prefs
        di -.-> ui
        di -.-> net
    end

    subgraph docker["Docker Compose (backend/docker-compose.yml)"]
        subgraph backend["Backend (:8080, Spring Boot 3.4 + Kotlin 2.1, JDK 21)"]
            sec["Spring Security +\nJwtAuthenticationFilter (Bearer JWT)"]
            api["REST Controllers\n(/api/v1/* + Swagger UI)"]
            svc["Service Layer\n(@Transactional, бизнес-логика)"]
            jdbc["Spring Data JDBC + JdbcClient"]
            flyway["Flyway Migrations\n+ SeedDataInitializer"]
            sec --> api --> svc --> jdbc
        end

        db[("PostgreSQL 16\n(:5432, том finapp_pg_data)")]
        jdbc --> db
        flyway --> db
    end

    user --> ui
    user -.->|"Браузер: /swagger-ui.html"| api
    net -->|"HTTP/JSON + Bearer JWT + multipart CSV\n(10.0.2.2:8080 или LAN IP)"| sec
```

### Топология локального развёртывания
- **Единый запуск без настройки (`backend/docker-compose.yml`)**: команда `docker compose up` в каталоге `backend/` поднимает оба контейнера — `postgres` (PostgreSQL 16) и `backend` (Spring Boot из `backend/Dockerfile` на `0.0.0.0:8080`) с преднастроенными переменными окружения, автоматическими миграциями Flyway, идемпотентной загрузкой демо-данных и живым Swagger UI (`/swagger-ui.html`).
- **Персистентность данных**: БД хранится в именованном Docker-томе `finapp_pg_data` (`/var/lib/postgresql/data`), `SeedDataInitializer` запускается только на пустой БД, Flyway работает без `clean`, а `FINAPP_JWT_SECRET` имеет стабильное дефолтное значение — данные и сессии переживают перезапуск контейнеров.
- **Гибридный режим разработки**: можно поднять только БД (`docker compose up -d postgres`) и запускать сервер локально (`./gradlew bootRun`).
- **Android**: стратегия **online-first** без локальной БД; `serverUrl`, `authToken` и данные вошедшего пользователя хранятся в DataStore Preferences, для локального HTTP без TLS включён `network_security_config.xml` (`cleartextTrafficPermitted="true"`).
- **CI (GitHub Actions)**: `.github/workflows/ci.yml` автоматически запускает линтеры и тесты обоих подпроектов при `push` и `pull_request`.

---

## 2. Границы модулей и правила зависимостей

### 2.1. Backend (`backend/src/main/kotlin/com/finapp/`)

Слоистая вертикально-модульная структура в одном Spring Boot приложении:

| Модуль / Слой | Ответственность | Правила границ и зависимостей |
|---|---|---|
| `config`, `common` | `SecurityConfig`, `JwtAuthenticationFilter`, `OpenApiConfig` (Swagger `bearerAuth`), сериализация денег (`BigDecimal` ↔ `"1250.00"`), `GlobalExceptionHandler` | Не зависят от доменных сервисов; защищают все `/api/v1/**` (кроме `/auth/login`, `/auth/register`) по JWT Bearer |
| `auth` | Пользователи, `JwtService`, `AuthService` (BCrypt + JWT), `AuthController` (`/login`, `/register`, `/me`), `SeedDataInitializer` | Единственные публичные эндпоинты `/api/v1/auth/{login,register}`; сидирование `demo` и `clean` запускается идемпотентно на пустой БД |
| `account` | Счета (`CARD`, `CASH`, `SAVINGS`, `CREDIT`), текущий баланс | Изменение баланса выполняется **только** через сервисы операций/импорта внутри `@Transactional` |
| `category` | Категории (`INCOME` / `EXPENSE`), постоянные `monthlyLimit`, правила `category_rules` | Системные категории (`"Прочее"`, `"Прочие доходы"`) защищены от удаления/переименования |
| `transaction` | Ручные операции (`INCOME`, `EXPENSE`, `TRANSFER`), пагинация и фильтры | Блокирует счета в порядке `ORDER BY id FOR UPDATE` перед изменением балансов |
| `csvimport` | Прямой парсинг CSV (`UTF-8`, `;`), мультимножественная дедупликация, аудит `import_batches` | Работает поверх `account` и `category` в одной транзакции; отклоняет невалидный файл атомарно |
| `report` | Месячные отчёты (`GET /reports/monthly`) и расчёт бюджетов (`GET /budgets`) | Read-only SQL-агрегации через `JdbcClient`; всегда исключают `TRANSFER` из доходов/расходов |

### 2.2. Android (`android/app/src/main/java/com/finapp/`)

| Слой / Фича | Ответственность | Правила границ и зависимостей |
|---|---|---|
| `core/preferences` | `AppPreferencesRepository` (DataStore: `serverUrl`, `authToken`, `currentUsername`, `currentDisplayName`) | Единственный локальный источник состояния; без Room/SQLite |
| `core/network` | `KtorClientFactory`, `ApiResult`, `BigDecimalSerializer`, DTO | Динамически подставляет `serverUrl` и `Authorization: Bearer <token>`, обрабатывает `401`; `Double`/`Float` для денег запрещены |
| `core/ui`, `core/di` | Material 3 тема, общие компоненты, Koin-модули | Собирают зависимости без кодогенерации (без Hilt) |
| `feature/*` | `auth`, `accounts`, `transactions`, `csvimport`, `budgets`, `report`, `settings` | Зависят от `core/*`, изолированы друг от друга (навигация через `MainActivity` / Compose Navigation) |

---

## 3. Архитектурные решения (ADR)

| ID | Решение | Почему выбрано и последствия |
|---|---|---|
| **ADR-01** | **Вход по паролю (JWT Bearer) + предзагруженный демо-аккаунт** | Stateless-аутентификация (`BCrypt` + JWT) через `/api/v1/auth/{login,register}` работает одинаково для Android и Swagger UI; `SeedDataInitializer` создаёт демо-пользователя `demo` (`>= 220` операций за 6 мес.) и чистого `clean`, изоляция проверяется по `user_id` из токена в каждом SQL-запросе |
| **ADR-02** | **Единая валюта `RUB`, `NUMERIC(19, 2)` + decimal-строки в JSON** | Исключает курсы валют и ошибки IEEE-754; в БД и Kotlin строго `BigDecimal`, в JSON — `"1250.00"` |
| **ADR-03** | **Spring Data JDBC + `JdbcClient` + Flyway (без JPA)** | Полный контроль над SQL-агрегациями, `SELECT ... FOR UPDATE` и батчами без N+1 и кэша; вставка новых UUID выполняется явно (`insert` / `JdbcClient`) |
| **ADR-04** | **Единая таблица операций с `target_account_id` для `TRANSFER`** | Исключает рассинхрон парных строк перевода; балансы обоих счетов обновляются под `ORDER BY id FOR UPDATE`, переводы исключаются из отчётов/бюджетов |
| **ADR-05** | **Прямой импорт CSV без предпросмотра + мультимножественная дедупликация** | Быстрый UX (выбрал счёт → выбрал файл → импортировано); сравнение кратности `(date, type, amount, normalizedDescription)` сохраняет одинаковые покупки за день без дублей при повторе |
| **ADR-06** | **Единый постоянный `monthlyLimit` на категорию** | Лимит не нужно задавать заново каждый месяц; хранится в `categories.monthly_limit` |
| **ADR-07** | **Android: Compose M3 + Koin + Ktor + DataStore (online-first, без Room)** | Лёгкий стек без KAPT/KSP и конфликтов оффлайн-синхронизации; сервер — единый источник правды |
| **ADR-08** | **Zero-config `docker compose up` в `backend/` + Swagger UI + GitHub Actions CI** | `backend/docker-compose.yml` + `backend/Dockerfile` запускают весь backend и PostgreSQL с томом `finapp_pg_data` без настройки; Swagger UI (`/swagger-ui.html`) открыт без токена с кнопкой `Authorize`; `.github/workflows/ci.yml` прогоняет линтеры и тесты на каждом PR/push |
