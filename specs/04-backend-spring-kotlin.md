# 04. Спецификация Backend (Spring Boot + Kotlin)

## 1. Технологический стек

- **Язык**: Kotlin `2.1.x` / JDK `21` (Toolchain 21)
- **Фреймворк**: Spring Boot `3.4.x` (Gradle Kotlin DSL `build.gradle.kts`)
- **Web**: Spring Web MVC (`spring-boot-starter-web`), `spring-boot-starter-validation`
- **JSON**: `jackson-module-kotlin` (сериализация `BigDecimal` как строки с `scale = 2` через кастомный сериализатор `MoneySerializer` или настройка `@JsonFormat(shape = STRING)` / value class `Money`)
- **Доступ к БД**: **Spring Data JDBC** (`spring-boot-starter-data-jdbc`) + PostgreSQL JDBC driver — без JPA/Hibernate, без lazy-loading и кэша первого уровня, с явными SQL-агрегациями через `JdbcClient` / `@Query`.
- **Миграции БД**: Flyway (`flyway-core`, `flyway-database-postgresql`)
- **БД**: PostgreSQL `16` (запускается через Docker Compose)
- **CSV-парсинг**: `com.github.doyaaaaaken:kotlin-csv-jvm` (или `org.apache.commons:commons-csv`)
- **Документация API**: `org.springdoc:springdoc-openapi-starter-webmvc-ui` (Swagger UI доступен локально по `http://localhost:8080/swagger-ui.html`)
- **Логирование**: SLF4J / Logback (стандартный Spring Boot)
- **Тестирование**: JUnit 5, MockK, Spring Boot Test (`MockMvc`), **Testcontainers (PostgreSQL)**

---

## 2. Структура проекта и пакетов (`backend/`)

```text
backend/
├── docker-compose.yml
├── build.gradle.kts
├── settings.gradle.kts
└── src/
    ├── main/
    │   ├── kotlin/com/finapp/
    │   │   ├── FinAppApplication.kt
    │   │   ├── config/
    │   │   │   ├── ProfileContextFilter.kt        # Извлечение и проверка X-Profile-Id
    │   │   │   ├── WebConfig.kt                   # CORS, сериализация денег
    │   │   │   └── OpenApiConfig.kt               # Заголовок X-Profile-Id в Swagger UI
    │   │   ├── common/
    │   │   │   ├── ApiException.kt                # Иерархия доменных исключений
    │   │   │   └── GlobalExceptionHandler.kt      # @RestControllerAdvice -> ErrorResponse
    │   │   ├── profile/
    │   │   │   ├── ProfileEntity.kt
    │   │   │   ├── ProfileRepository.kt
    │   │   │   ├── ProfileController.kt
    │   │   │   └── SeedDataInitializer.kt         # Сидирование 2 профилей (200+ ops и пустой)
    │   │   ├── account/
    │   │   │   ├── AccountEntity.kt
    │   │   │   ├── AccountRepository.kt
    │   │   │   ├── AccountService.kt
    │   │   │   └── AccountController.kt
    │   │   ├── category/
    │   │   │   ├── CategoryEntity.kt
    │   │   │   ├── CategoryRuleEntity.kt
    │   │   │   ├── CategoryRepository.kt
    │   │   │   ├── CategoryRuleRepository.kt
    │   │   │   ├── CategoryService.kt
    │   │   │   ├── BudgetService.kt
    │   │   │   └── CategoryController.kt          # /categories, /budgets, /category-rules
    │   │   ├── transaction/
    │   │   │   ├── TransactionEntity.kt
    │   │   │   ├── TransactionRepository.kt       # Включая JdbcClient фильтры и пагинацию
    │   │   │   ├── TransactionService.kt
    │   │   │   └── TransactionController.kt
    │   │   ├── csvimport/
    │   │   │   ├── ImportBatchEntity.kt
    │   │   │   ├── ImportBatchRepository.kt
    │   │   │   ├── CsvStatementParser.kt
    │   │   │   ├── CsvImportService.kt
    │   │   │   └── CsvImportController.kt
    │   │   └── report/
    │   │       ├── MonthlyReportService.kt
    │   │       └── ReportController.kt
    │   └── resources/
    │       ├── application.yml
    │       └── db/migration/
    │           └── V1__init_schema.sql
    └── test/
        └── kotlin/com/finapp/
            ├── IntegrationTestBase.kt             # Singleton Testcontainers PostgreSQL
            ├── CsvDeduplicationIntegrationTest.kt
            ├── TransactionBalanceIntegrationTest.kt
            ├── BudgetAndReportIntegrationTest.kt
            └── SeedDataIntegrationTest.kt
```

---

## 3. Ключевые технические детали реализации

### 3.1. Обработка `X-Profile-Id`
- Реализуется через `OncePerRequestFilter` (`ProfileContextFilter`) или `HandlerInterceptor` + `HandlerMethodArgumentResolver` (например, `@CurrentProfile profileId: UUID`):
  - Пропускает `GET /api/v1/profiles`, `/swagger-ui/**`, `/v3/api-docs/**`, `/actuator/health`.
  - Для остальных путей `/api/v1/**`: читает заголовок `X-Profile-Id`, парсит `UUID.fromString`, проверяет существование профиля в `ProfileRepository.existsById(profileId)`.
  - При отсутствии/ошибке возвращает JSON `ErrorResponse` со статусом `400` или `404` ещё до контроллера (или передаёт в `HandlerExceptionResolver`).

### 3.2. Особенности Spring Data JDBC
- В отличие от JPA, в Spring Data JDBC таблицы маппятся на простые `data class` с `@Table("...")` и `@Id`.
- Поскольку `UUID` генерируются приложением (`UUID.randomUUID()`), чтобы Spring Data JDBC корректно выполнял `INSERT` вместо `UPDATE` при `save(entity)` с заранее заданным `id`:
  - либо сущности реализуют `Persistable<UUID>` с `@Transient private var isNewEntity: Boolean = true`,
  - либо вставка выполняется явно через `JdbcAggregateTemplate.insert(entity)` / `JdbcClient` (рекомендуется для максимальной прозрачности).
- Сложные запросы (динамическая фильтрация операций по `accountId`, `categoryId`, `type`, `dateFrom`, `dateTo`, `search`, агрегация отчёта за месяц и расчёт трат по категориям) реализуются через Spring `JdbcClient` с именованными параметрами — это даёт чистый типобезопасный SQL без лишних запросов (N+1 отсутствует по дизайну).

### 3.3. Целостность балансов и блокировки
- Любая операция, меняющая баланс (`createTransaction`, `updateTransaction`, `deleteTransaction`, `importCsv`):
  - Помечена `@Transactional`.
  - Перед изменением баланса блокирует затронутый(е) счёт(а) запросом `SELECT id FROM accounts WHERE id IN (:ids) AND profile_id = :profileId ORDER BY id FOR UPDATE`.
  - **Важно**: при `TRANSFER` (или `updateTransaction`, затрагивающем два счёта) блокировка счетов выполняется **в порядке возрастания `UUID` (`ORDER BY id`)**, что полностью исключает deadlock при конкурентных встречных переводах.
- Изменение баланса выполняется атомарным SQL-выражением (`UPDATE accounts SET balance = balance + :delta WHERE id = :id`).

### 3.4. Безопасность при локальном запуске
- Сервер слушает на `0.0.0.0:8080` (`server.address=0.0.0.0`), чтобы принимать запросы как с локального эмулятора (`10.0.2.2`), так и с физического Android-устройства в локальной Wi-Fi сети (`http://<LAN-IP>:8080`).
- Максимальный размер загружаемого файла Spring Multipart:
  ```yaml
  spring:
    servlet:
      multipart:
        max-file-size: 5MB
        max-request-size: 6MB
  ```

---

## 4. Инфраструктура локального запуска

### `docker-compose.yml`
```yaml
services:
  postgres:
    image: postgres:16-alpine
    container_name: finapp-postgres
    environment:
      POSTGRES_DB: finapp
      POSTGRES_USER: finapp
      POSTGRES_PASSWORD: finapp_dev_password
    ports:
      - "5432:5432"
    volumes:
      - finapp_pg_data:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U finapp -d finapp"]
      interval: 5s
      timeout: 3s
      retries: 5

volumes:
  finapp_pg_data:
```

### `application.yml` (ключевые настройки)
```yaml
server:
  port: 8080
  address: 0.0.0.0

spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/finapp
    username: finapp
    password: finapp_dev_password
  flyway:
    enabled: true
    locations: classpath:db/migration
  jackson:
    serialization:
      write-dates-as-timestamps: false

finapp:
  seed:
    enabled: true
```

---

## 5. План тестирования бэкенда

1. **Unit-тесты**:
   - `CsvStatementParserTest`: UTF-8 BOM, разделитель `;`, кавычки с `;`, некорректная дата, сумма `0.00`, лишние колонки, пустой файл.
   - `CategoryAutoMatcherTest`: порядок приоритетов правил, регистронезависимость, совпадение направления `INCOME`/`EXPENSE`, fallback на `"Прочее"` / `"Прочие доходы"`.
2. **Integration-тесты (Testcontainers + PostgreSQL + MockMvc)**:
   - `SeedDataIntegrationTest`: проверка наличия ровно 2 профилей; у Профиля 1 `>= 200` операций за 6 месяцев и согласованные балансы; у Профиля 2 — 0 счетов и 0 операций.
   - `TransactionBalanceIntegrationTest`: создание/редактирование/удаление `INCOME`, `EXPENSE`, `TRANSFER`, проверка изоляции профилей (`404` при чужом `X-Profile-Id`), проверка `409` при удалении счёта с операциями.
   - `CsvDeduplicationIntegrationTest`:
     - импорт файла с двумя одинаковыми покупками в один день -> сохраняются обе (2 записи, баланс уменьшен на 2x);
     - повторный импорт того же файла -> `importedCount = 0`, `skippedDuplicatesCount = N`, баланс не изменился;
     - импорт пересекающейся расширенной выписки -> вставляются только недостающие операции.
   - `BudgetAndReportIntegrationTest`: исключение `TRANSFER` из доходов/расходов отчёта и бюджета, корректность расчёта `sharePercent`, `WARNING` (`>= 80%`) и `EXCEEDED` (`> 100%`), фильтр по `accountId`.
