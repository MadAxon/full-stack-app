# ARCHITECTURE.md — Архитектура системы Personal Finance

Единый канонический документ системной архитектуры, границ модулей и ключевых архитектурных решений (ADR) для full-stack приложения учёта личных финансов.  
Детальные контракты БД, REST API, CSV-импорта и экранов зафиксированы в [`specs/`](./specs/README.md).

---

## 1. Контейнерная архитектура (Container Diagram)

```mermaid
flowchart LR
    user["Пользователь"]

    subgraph android["Android-клиент (Kotlin, minSdk 26)"]
        ui["Jetpack Compose + Material 3\n(Feature ViewModels / StateFlow)"]
        di["Koin DI"]
        prefs["DataStore Preferences\n(serverUrl, activeProfileId)"]
        net["Ktor Client + OkHttp\n(kotlinx.serialization, BigDecimal)"]
        ui --> net
        ui --> prefs
        di -.-> ui
        di -.-> net
    end

    subgraph host["Локальный хост (0.0.0.0:8080)"]
        subgraph backend["Backend (Spring Boot 3.4 + Kotlin 2.1, JDK 21)"]
            filter["ProfileContextFilter\n(X-Profile-Id)"]
            api["REST Controllers\n(/api/v1/* + OpenAPI)"]
            svc["Service Layer\n(@Transactional, бизнес-логика)"]
            jdbc["Spring Data JDBC + JdbcClient"]
            flyway["Flyway Migrations\n+ SeedDataInitializer"]
            filter --> api --> svc --> jdbc
        end

        db[("PostgreSQL 16\n(Docker Compose :5432)")]
        jdbc --> db
        flyway --> db
    end

    user --> ui
    net -->|"HTTP/JSON + multipart CSV\n(10.0.2.2:8080 или LAN IP)"| filter
```

### Топология локального развёртывания
- **БД**: PostgreSQL 16 в Docker Compose (`localhost:5432`, том `finapp_pg_data`).
- **Backend**: локальный Spring Boot процесс на `0.0.0.0:8080`, доступный эмулятору (`http://10.0.2.2:8080`) и физическим устройствам в локальной Wi-Fi сети (`http://<LAN-IP>:8080`).
- **Android**: стратегия **online-first** без локальной БД; настройка адреса сервера и активного профиля хранится в DataStore Preferences, для локального HTTP без TLS включён `network_security_config.xml` (`cleartextTrafficPermitted="true"`).

---

## 2. Границы модулей и правила зависимостей

### 2.1. Backend (`backend/src/main/kotlin/com/finapp/`)

Слоистая вертикально-модульная структура в одном Spring Boot приложении:

| Модуль / Слой | Ответственность | Правила границ и зависимостей |
|---|---|---|
| `config`, `common` | `ProfileContextFilter`, сериализация денег (`BigDecimal` ↔ `"1250.00"`), единый `GlobalExceptionHandler` | Не зависят от доменных сервисов; фильтруют все запросы `/api/v1/**` (кроме `/profiles`) по `X-Profile-Id` |
| `profile` | Локальные профили и `SeedDataInitializer` (2 профиля при старте) | Единственный эндпоинт без `X-Profile-Id`; сидирование запускается идемпотентно на пустой БД |
| `account` | Счета (`CARD`, `CASH`, `SAVINGS`, `CREDIT`), текущий баланс | Изменение баланса выполняется **только** через сервисы операций/импорта внутри `@Transactional` |
| `category` | Категории (`INCOME` / `EXPENSE`), постоянные `monthlyLimit`, правила `category_rules` | Системные категории (`"Прочее"`, `"Прочие доходы"`) защищены от удаления/переименования |
| `transaction` | Ручные операции (`INCOME`, `EXPENSE`, `TRANSFER`), пагинация и фильтры | Блокирует счета в порядке `ORDER BY id FOR UPDATE` перед изменением балансов |
| `csvimport` | Прямой парсинг CSV (`UTF-8`, `;`), мультимножественная дедупликация, аудит `import_batches` | Работает поверх `account` и `category` в одной транзакции; отклоняет невалидный файл атомарно |
| `report` | Месячные отчёты (`GET /reports/monthly`) и расчёт бюджетов (`GET /budgets`) | Read-only SQL-агрегации через `JdbcClient`; всегда исключают `TRANSFER` из доходов/расходов |

### 2.2. Android (`android/app/src/main/java/com/finapp/`)

| Слой / Фича | Ответственность | Правила границ и зависимостей |
|---|---|---|
| `core/preferences` | `AppPreferencesRepository` (DataStore: `serverUrl`, `activeProfileId`) | Единственный локальный источник состояния; без Room/SQLite |
| `core/network` | `KtorClientFactory`, `ApiResult`, `BigDecimalSerializer`, DTO | Динамически подставляет `serverUrl` и `X-Profile-Id`; `Double`/`Float` для денег запрещены |
| `core/ui`, `core/di` | Material 3 тема, общие компоненты, Koin-модули | Собирают зависимости без кодогенерации (без Hilt) |
| `feature/*` | `accounts`, `transactions`, `csvimport`, `budgets`, `report`, `settings` | Зависят от `core/*`, изолированы друг от друга (навигация через `MainActivity` / Compose Navigation) |

---

## 3. Архитектурные решения (ADR)

| ID | Решение | Альтернатива | Почему выбрано и последствия |
|---|---|---|---|
| **ADR-01** | **2 локальных профиля без авторизации (`X-Profile-Id`)** | JWT + регистрация / один профиль | Убирает лишний auth-код для локального использования и сразу даёт демо-профиль (200+ операций за 6 мес.) и чистый профиль; изоляция проверяется на каждом SQL-запросе |
| **ADR-02** | **Единая валюта `RUB`, `NUMERIC(19, 2)` + decimal-строки в JSON** | Мультивалютность / `Double` | Исключает курсы валют и ошибки округления IEEE-754; в БД и Kotlin строго `BigDecimal`, в JSON — `"1250.00"` |
| **ADR-03** | **Spring Data JDBC + `JdbcClient` + Flyway (без JPA)** | Spring Data JPA / Hibernate | Полный контроль над SQL-агрегациями, `SELECT ... FOR UPDATE` и батчами без N+1 и скрытого кэша; требуется явная работа со вставкой UUID (`Persistable` / `insert`) |
| **ADR-04** | **Единая таблица операций с `target_account_id` для `TRANSFER`** | Две парные строки с `transfer_group_id` | Исключает рассинхрон «половинок» перевода; переводы обновляют балансы обоих счетов (`ORDER BY id FOR UPDATE`) и легко исключаются из отчётов/бюджетов |
| **ADR-05** | **Прямой импорт CSV без предпросмотра + мультимножественная дедупликация** | Двухэтапный preview / уникальный хэш строки | Простой UX (выбрал счёт → выбрал файл → импортировано); сравнение кратности `(date, type, amount, normalizedDescription)` сохраняет 2 одинаковых кофе в день и не плодит дубли при повторном импорте |
| **ADR-06** | **Единый постоянный `monthlyLimit` на категорию** | Лимиты с историей по `YYYY-MM` | Не нужно настраивать бюджет каждый месяц заново; экономит таблицы, но изменение лимита влияет на отображение прошлых месяцев |
| **ADR-07** | **Android: Compose M3 + Koin + Ktor + DataStore (online-first, без Room)** | Hilt + Retrofit + Room offline-first | Лёгкий быстрый стек без кодогенерации KAPT/KSP и конфликтов синхронизации; сервер — единый источник правды (при недоступности показывается экран повтора/настроек URL) |
