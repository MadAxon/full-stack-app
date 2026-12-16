# backend/AGENTS.md — Правила для Spring Kotlin бэкенда

Дополняет корневой `../AGENTS.md` для директории `backend/`. Доменные инварианты из `../AGENTS.md` здесь не повторяются.

---

## 1. Зафиксированный стек

- **Kotlin `2.1.x`**, **JDK `17`**, **Spring Boot `3.4.x`** (Gradle Kotlin DSL).
- **Безопасность**: Spring Security (`spring-boot-starter-security`, `BCryptPasswordEncoder`) + stateless JWT (`io.jsonwebtoken:jjwt-*`).
- **БД**: Spring Data JDBC + `JdbcClient` + Flyway + PostgreSQL 16. **Запрещены** JPA / Hibernate, QueryDSL и lazy-loading мапперы.
- **CSV / OpenAPI / Health**: `commons-csv`, `springdoc-openapi-starter-webmvc-ui` (`/swagger-ui.html`, схема `bearerAuth`), `spring-boot-starter-actuator` (`/actuator/health`).
- **Тесты**: JUnit 5, MockK, `MockMvc`, Testcontainers PostgreSQL.

---

## 2. Правила реализации

1. **Пакеты**: `com.finapp.{config, common, auth, account, category, transaction, csvimport, report}` (см. `../specs/04-backend-spring-kotlin.md`).
2. **Вставка UUID в Spring Data JDBC**: `UUID.randomUUID()` генерируется приложением; вставку новых записей выполняй явно через `JdbcAggregateTemplate.insert(...)` или `JdbcClient` (чтобы `save()` не выполнял `UPDATE`).
3. **Транзакции и блокировки балансов**:
   - Создание/изменение/удаление операций и импорт CSV — строго в `@Transactional`.
   - Перед изменением балансов блокируй счета в детерминированном порядке `SELECT id FROM accounts WHERE id IN (:ids) AND user_id = :userId ORDER BY id FOR UPDATE` (защита от deadlock при `TRANSFER`).
   - Обновляй баланс атомарно (`UPDATE accounts SET balance = balance + :delta WHERE id = :id`); прямое изменение баланса через `PUT /accounts/{id}` запрещено.
4. **Изоляция `user_id`**: `JwtAuthenticationFilter` валидирует `Authorization: Bearer <token>` и помещает `userId` в `SecurityContextHolder`, а каждый SQL-запрос к доменным таблицам обязан фильтровать по `user_id`.
5. **Сидирование и персистентность**: идемпотентный `SeedDataInitializer` запускается при пустой таблице `users` (создаёт `demo` / `demo1234` с `Random(42)` и `clean` / `clean1234` по `../specs/01-domain-and-database.md`, раздел 4), не затирает существующие данные при перезапуске.

---

## 3. Запуск и Quality Gate

- **Полный запуск (без настройки)**: `docker compose up --build` в каталоге `backend/` поднимает `postgres` (с томом `finapp_pg_data`) и `backend` (`:8080`, Swagger UI `/swagger-ui.html`).
- **Гибридный режим**: `docker compose up -d postgres` | Сервер (`0.0.0.0:8080`): `.\gradlew.bat bootRun`.
- **Обязательная проверка после изменений** (идентична job `backend` в `../.github/workflows/ci.yml`, требуется запущенный Docker для Testcontainers):
  ```powershell
  .\gradlew.bat ktlintCheck detekt test
  ```
