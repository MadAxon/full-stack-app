# backend/AGENTS.md — Правила для Spring Kotlin бэкенда

Эти правила дополняют корневой `../AGENTS.md` и действуют внутри директории `backend/`.

---

## 1. Зафиксированный стек (без замен)

- **Kotlin `2.1.x`**, **JDK `21`**, **Spring Boot `3.4.x`** (Gradle Kotlin DSL).
- **Spring Data JDBC + `JdbcClient` + Flyway + PostgreSQL 16**.
  - **Запрещено добавлять JPA / Hibernate** (`spring-boot-starter-data-jpa`), QueryDSL или мапперы с lazy-loading.
- **OpenAPI**: `springdoc-openapi-starter-webmvc-ui`.
- **Тесты**: JUnit 5, MockK, `MockMvc`, **Testcontainers PostgreSQL**.

---

## 2. Архитектура и правила работы с БД

1. **Пакеты**: `com.finapp.{config, common, profile, account, category, transaction, csvimport, report}`.
2. **UUID-сущности в Spring Data JDBC**:
   - Идентификаторы генерируются на уровне приложения (`UUID.randomUUID()`).
   - Для вставки новых записей используй явный `JdbcAggregateTemplate.insert(...)` / `JdbcClient` или `Persistable<UUID>`, чтобы Spring Data JDBC не путал `INSERT` и `UPDATE`.
3. **Транзакционность и блокировки балансов**:
   - Любое создание, изменение или удаление операции и CSV-импорт выполняются в `@Transactional`.
   - Затронутые счета предварительно блокируются в детерминированном порядке `ORDER BY id FOR UPDATE` (исключает deadlock при `TRANSFER` между двумя счетами).
   - Баланс обновляется атомарно в SQL (`UPDATE accounts SET balance = balance + :delta WHERE id = :id`) и **не редактируется** напрямую через `PUT /accounts/{id}`.
4. **Изоляция профилей**:
   - `ProfileContextFilter` проверяет `X-Profile-Id` для всех эндпоинтов `/api/v1/**`, кроме `GET /api/v1/profiles`.
   - Каждый SQL-запрос к счетам, категориям, правилам, операциям и импортам обязан фильтровать по `profile_id`.
5. **Деньги в JSON и БД**:
   - В PostgreSQL: `NUMERIC(19, 2)`. В Kotlin: `BigDecimal` со scale `2` и `RoundingMode.HALF_UP`.
   - В REST DTO: сериализация/десериализация как строковое decimal-представление (`"1250.00"`).

---

## 3. Импорт CSV и Сидирование

- **CSV**: реализация строго по `../specs/03-csv-import.md` (`UTF-8` с удалением опционального BOM, разделитель `;`, заголовок `date;amount;description`, валидация до записи, мультимножественная дедупликация с сохранением одинаковых покупок за один день, автокатегоризация по `category_rules`, fallback в `"Прочее"` / `"Прочие доходы"`).
- **Seed Data**: `SeedDataInitializer` запускается при пустой таблице `profiles`, использует детерминированный `Random(42)` и создаёт Профиль 1 (`>= 220` операций за последние 6 месяцев с согласованными балансами) и пустой Профиль 2.

---

## 4. Локальный запуск и обязательные проверки

- Поднять PostgreSQL: `docker compose up -d` (из `backend/`).
- Проверить запуск: `.\gradlew.bat bootRun` (сервер слушает `0.0.0.0:8080`, Swagger UI: `/swagger-ui.html`).
- **Обязательный Quality Gate после любых изменений**:
  ```powershell
  .\gradlew.bat test
  ```
  Должны пройти все unit-тесты и интеграционные тесты на Testcontainers PostgreSQL (для прогона требуется запущенный Docker). Не отключай и не `@Disabled`-маркируй падающие тесты.
