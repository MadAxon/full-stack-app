# 04. Спецификация Backend (Spring Boot + Kotlin)

## 1. Технологический стек

- **Язык**: Kotlin `2.1.x` / JDK `17` (Toolchain 17)
- **Фреймворк**: Spring Boot `3.4.x` (Gradle Kotlin DSL `build.gradle.kts`)
- **Web**: Spring Web MVC (`spring-boot-starter-web`), `spring-boot-starter-validation`
- **Безопасность**: Spring Security (`spring-boot-starter-security`, `BCryptPasswordEncoder`) + stateless JWT (`io.jsonwebtoken:jjwt-api`, `jjwt-impl`, `jjwt-jackson`)
- **JSON**: `jackson-module-kotlin` (кастомный сериализатор/десериализатор `BigDecimal` ↔ decimal-строка с `scale = 2`, например `"1250.00"`)
- **Доступ к БД**: **Spring Data JDBC** (`spring-boot-starter-data-jdbc`) + PostgreSQL JDBC driver — без JPA/Hibernate, без lazy-loading и кэша первого уровня, с явными SQL-агрегациями через `JdbcClient`.
- **Миграции БД**: Flyway (`flyway-core`, `flyway-database-postgresql`, `clean-disabled = true`)
- **БД**: PostgreSQL `16` (запускается вместе с backend через `backend/docker-compose.yml` с постоянным томом `finapp_pg_data`)
- **CSV-парсинг**: `org.apache.commons:commons-csv`
- **Документация API**: `org.springdoc:springdoc-openapi-starter-webmvc-ui` (живой Swagger UI: `http://localhost:8080/swagger-ui.html`, OpenAPI JSON: `/v3/api-docs`, схема `bearerAuth`)
- **Мониторинг**: `spring-boot-starter-actuator` (`/actuator/health`)
- **Логирование**: SLF4J / Logback (стандартный Spring Boot)
- **Тестирование**: JUnit 5, MockK, Spring Boot Test (`MockMvc`), **Testcontainers (PostgreSQL)**
- **Линтер и статический анализ**: `org.jlleitschuh.gradle.ktlint` (`ktlintCheck`, правила в корневом `.editorconfig`) и `io.gitlab.arturbosch.detekt` (`detekt`, общий конфиг `../config/detekt/detekt.yml`, `buildUponDefaultConfig = true`, `warningsAsErrors = true`)

---

## 2. Структура проекта и пакетов (`backend/`)

```text
backend/
├── Dockerfile                           # Multi-stage сборка backend (JDK 17 -> JRE 17)
├── docker-compose.yml                   # Сервисы postgres + backend без внешней настройки
├── build.gradle.kts
├── settings.gradle.kts
└── src/
    ├── main/
    │   ├── kotlin/com/finapp/
    │   │   ├── FinAppApplication.kt
    │   │   ├── config/
    │   │   │   ├── SecurityConfig.kt              # SecurityFilterChain, BCrypt, публичные пути
    │   │   │   ├── JwtAuthenticationFilter.kt     # Разбор Bearer JWT -> SecurityContextHolder
    │   │   │   ├── WebConfig.kt                   # CORS, сериализация денег
    │   │   │   └── OpenApiConfig.kt               # Swagger UI + bearerAuth (JWT) + демо-подсказка
    │   │   ├── common/
    │   │   │   ├── ApiException.kt                # Иерархия доменных исключений
    │   │   │   └── GlobalExceptionHandler.kt      # @RestControllerAdvice -> ErrorResponse
    │   │   ├── auth/
    │   │   │   ├── UserEntity.kt
    │   │   │   ├── UserRepository.kt
    │   │   │   ├── JwtService.kt                  # Генерация и валидация HS256 JWT
    │   │   │   ├── AuthService.kt                 # login, register (+ fallback-категории), me
    │   │   │   ├── AuthController.kt              # /api/v1/auth/{login,register,me}
    │   │   │   └── SeedDataInitializer.kt         # Идемпотентный сид: demo (>= 220 ops) и clean
    │   │   ├── account/
    │   │   │   ├── AccountEntity.kt
    │   │   │   ├── AccountRepository.kt
    │   │   │   ├── AccountService.kt
    │   │   │   └── AccountController.kt
    │   │   ├── category/
    │   │   │   ├── CategoryEntity.kt
    │   │   │   ├── CategoryRuleEntity.kt
    │   │   │   ├── CategoryRepository.kt
    │   │   │   ├── CategoryAllocationRepository.kt  # Перенос и слияние расходных долей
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
    │           ├── V1__init_schema.sql
    │           ├── V2__expense_allocations.sql
    │           └── V3__expense_allocation_reassignment_integrity.sql
    └── test/
        └── kotlin/com/finapp/
            ├── IntegrationTestBase.kt             # Singleton Testcontainers PostgreSQL
            ├── AuthIntegrationTest.kt
            ├── CsvDeduplicationIntegrationTest.kt
            ├── TransactionBalanceIntegrationTest.kt
            ├── BudgetAndReportIntegrationTest.kt
            └── SeedDataIntegrationTest.kt
```

---

## 3. Ключевые технические детали реализации

### 3.1. Аутентификация, JWT и изоляция `user_id`
- Реализуется через `SecurityConfig` (`SessionCreationPolicy.STATELESS`, CSRF отключён) и `JwtAuthenticationFilter` (`OncePerRequestFilter`):
  - **Публичные пути** (`permitAll`): `POST /api/v1/auth/login`, `POST /api/v1/auth/register`, `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`, `/actuator/health`.
  - Для остальных `/api/v1/**`: читает заголовок `Authorization: Bearer <token>`, проверяет подпись (`HMAC-SHA256`) и срок действия JWT, извлекает `userId` (`UUID`) и помещает principal в `SecurityContextHolder`.
  - При отсутствии или невалидности токена `AuthenticationEntryPoint` возвращает JSON `ErrorResponse` со статусом `401 Unauthorized` (`UNAUTHORIZED` / `INVALID_TOKEN`).
  - Каждый SQL-запрос к доменным таблицам обязан фильтровать по `user_id = :userId`.

### 3.2. Особенности Spring Data JDBC
- Таблицы маппятся на простые `data class` с `@Table("...")` и `@Id`.
- Поскольку `UUID` генерируются приложением (`UUID.randomUUID()`), вставка новых записей выполняется явно через `JdbcAggregateTemplate.insert(entity)` или `JdbcClient` (чтобы Spring Data JDBC не выполнял `UPDATE` вместо `INSERT`).
- Динамическая фильтрация операций, агрегация месячного отчёта и расчёт бюджетов реализуются через `JdbcClient` с именованными параметрами (без N+1 запросов). Расходные категории и суммы долей хранятся в `expense_allocations`; слой операций обеспечивает legacy-совместимость `categoryId`, проверяет и атомарно сохраняет доли вместе с родительской операцией. Бюджеты и отчёты агрегируют расходные доли, тогда как балансы учитывают полную сумму родительской операции.

### 3.3. Целостность балансов и блокировки
- Любая операция, меняющая баланс (`createTransaction`, `updateTransaction`, `deleteTransaction`, `importCsv`):
  - Помечена `@Transactional`.
  - Перед изменением баланса блокирует затронутый(е) счёт(а) запросом `SELECT id FROM accounts WHERE id IN (:ids) AND user_id = :userId ORDER BY id FOR UPDATE`.
  - **Важно**: при `TRANSFER` (или `updateTransaction`, затрагивающем два счёта) блокировка счетов выполняется **в порядке возрастания `UUID` (`ORDER BY id`)**, что полностью исключает deadlock при конкурентных встречных переводах.
- Изменение баланса выполняется атомарным SQL-выражением (`UPDATE accounts SET balance = balance + :delta WHERE id = :id`).

### 3.4. Персистентность, Swagger UI и локальная безопасность
- Сервер слушает на `0.0.0.0:8080` (`server.address=0.0.0.0`), чтобы принимать запросы с хоста, из Docker-сети, с локального эмулятора (`10.0.2.2`) и с физического Android-устройства в локальной Wi-Fi сети (`http://<LAN-IP>:8080`).
- **Персистентность**: PostgreSQL хранит файлы в именованном томе `finapp_pg_data`; Flyway настроен с `clean-disabled: true`; `SeedDataInitializer` проверяет наличие записей в `users` и ничего не перезаписывает при повторном старте; `FINAPP_JWT_SECRET` имеет стабильное дефолтное значение, чтобы выданные токены не протухали при перезапуске контейнера.
- **Живой Swagger UI**: `OpenApiConfig` регистрирует `SecurityScheme` `bearerAuth` (`HTTP Bearer`, `JWT`) и описание с подсказкой демо-доступа (`demo` / `demo1234`), страница `/swagger-ui.html` включена всегда.
- Максимальный размер загружаемого файла Spring Multipart:
  ```yaml
  spring:
    servlet:
      multipart:
        max-file-size: 5MB
        max-request-size: 6MB
  ```

---

## 4. Инфраструктура запуска (`backend/docker-compose.yml` + `backend/Dockerfile`)

Запуск в чистом окружении без предварительной настройки выполняется одной командой из `backend/`:
```powershell
docker compose up --build
```

### `backend/Dockerfile` (целевая структура)
- **Stage 1 (`builder`)**: `eclipse-temurin:17-jdk-alpine`, копирует Gradle Wrapper и `build.gradle.kts`, собирает `./gradlew bootJar --no-daemon`.
- **Stage 2 (`runtime`)**: `eclipse-temurin:17-jre-alpine`, непривилегированный пользователь, копирует `app.jar`, открывает порт `8080`, запускает `java -jar /app/app.jar`.

### `backend/docker-compose.yml`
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
    restart: unless-stopped

  backend:
    build:
      context: .
      dockerfile: Dockerfile
    container_name: finapp-backend
    depends_on:
      postgres:
        condition: service_healthy
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/finapp
      SPRING_DATASOURCE_USERNAME: finapp
      SPRING_DATASOURCE_PASSWORD: finapp_dev_password
      FINAPP_JWT_SECRET: finapp-local-dev-jwt-secret-key-min-32-bytes-long
    ports:
      - "8080:8080"
    restart: unless-stopped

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
    url: ${SPRING_DATASOURCE_URL:jdbc:postgresql://localhost:5432/finapp}
    username: ${SPRING_DATASOURCE_USERNAME:finapp}
    password: ${SPRING_DATASOURCE_PASSWORD:finapp_dev_password}
  flyway:
    enabled: true
    clean-disabled: true
    locations: classpath:db/migration
  jackson:
    serialization:
      write-dates-as-timestamps: false

springdoc:
  swagger-ui:
    enabled: true
    path: /swagger-ui.html

management:
  endpoints:
    web:
      exposure:
        include: health

finapp:
  seed:
    enabled: true
  jwt:
    secret: ${FINAPP_JWT_SECRET:finapp-local-dev-jwt-secret-key-min-32-bytes-long}
    expiration-seconds: 86400
```

---

## 5. План тестирования бэкенда и CI (GitHub Actions)

### Интеграционные проверки распределения расходов

Интеграционные проверки охватывают следующие сценарии:
- Создание, редактирование и удаление `EXPENSE` с одной или несколькими долями: сумма долей равна `amount`; запросы с неверной суммой, пустым списком, неположительной долей, повторяющимся `categoryId`, категорией неверного типа или чужой категорией отклоняются.
- Legacy `categoryId` создаёт одну долю на полную сумму; одновременная передача `categoryId` и `allocations` отклоняется.
- Операция на 3 000.00 с долями 2 000.00 в «Продукты» и 1 000.00 в «Дом» уменьшает баланс ровно на 3 000.00; изменение и удаление операции с долями выполняются атомарно.
- Месячный бюджет показывает 2 000.00 и 1 000.00 в соответствующих категориях; `totalSpent` и `totalExpense` равны 3 000.00; сумма `expenseBreakdown` равна `totalExpense`, двойного учёта категорий и долей нет.
- Фильтр по счёту в отчёте ограничивает родительские операции до суммирования долей; `TRANSFER` не включается в расходы и бюджеты.
- Отложенный constraint-триггер отклоняет перенос доли, если после переноса исходная или целевая операция нарушает инварианты долей.
- Миграция переносит существующий расход в одну долю по прежней категории на полную сумму операции, не меняя баланс.
- Повторный и пересекающийся CSV-импорт сохраняет распределение существующей покупки; импорт нового расхода создаёт одну первоначальную долю; автосопоставление не преобразует расход с несколькими долями в `TRANSFER`.

1. **Unit-тесты**:
   - `CsvStatementParserTest`: UTF-8 BOM, разделитель `;`, кавычки с `;`, некорректная дата, сумма `0.00`, лишние колонки, пустой файл.
   - `CategoryAutoMatcherTest`: порядок приоритетов правил, регистронезависимость, совпадение направления `INCOME`/`EXPENSE`, fallback на `"Прочее"` / `"Прочие доходы"`.
2. **Integration-тесты (Testcontainers + PostgreSQL + MockMvc)**:
   - `SeedDataIntegrationTest`: проверка наличия ровно 2 пользователей (`demo` и `clean`) и идемпотентности при повторном запуске; у `demo` `>= 220` операций за 6 месяцев и согласованные балансы; у `clean` — 0 счетов и 0 операций.
   - `AuthIntegrationTest`: вход по паролю (`demo` / `demo1234`), неверный пароль (`401`), регистрация нового пользователя (`201`, автосоздание системных категорий), занятый `username` (`409`), `401` без токена, `GET /api/v1/auth/me`, доступность `/swagger-ui.html` и `/v3/api-docs` без токена.
   - `TransactionBalanceIntegrationTest`: создание/редактирование/удаление `INCOME`, `EXPENSE`, `TRANSFER`, проверка изоляции данных пользователей (`404` при обращении к чужим ресурсам с другим JWT), проверка `409` при удалении счёта с операциями.
   - `CsvDeduplicationIntegrationTest`:
     - импорт файла с двумя одинаковыми покупками в один день -> сохраняются обе (2 записи, баланс уменьшен на 2x);
     - повторный импорт того же файла -> `importedCount = 0`, `skippedDuplicatesCount = N`, баланс не изменился;
     - импорт пересекающейся расширенной выписки -> вставляются только недостающие операции;
     - импорт отдельных CSV-расхода и равного ему CSV-дохода на другом счёте с похожими описаниями -> одна запись `TRANSFER`, корректные балансы и месячный отчёт; обычная покупка той же суммы с несхожим описанием остаётся `EXPENSE`;
     - повторный импорт сопоставленной стороны переводной пары пропускается как дубликат; ручные и неоднозначные кандидаты автоматически не преобразуются.
   - `BudgetAndReportIntegrationTest`: исключение `TRANSFER` из доходов/расходов отчёта и бюджета, корректность расчёта `sharePercent`, `WARNING` (`>= 80%`) и `EXCEEDED` (`> 100%`), фильтр по `accountId`.
3. **Линтер и статический анализ (`.\gradlew.bat ktlintCheck detekt test`)**:
   - `ktlintCheck` — проверка форматирования Kotlin-кода по корневому `.editorconfig`.
   - `detekt` — проверка правил качества и архитектуры Kotlin по `../config/detekt/detekt.yml` (`maxIssues: 0`).
4. **GitHub Actions (`.github/workflows/ci.yml`)**:
   - Триггеры: `push` и `pull_request`.
   - Job `backend` на `ubuntu-latest` (JDK 17 Temurin + кэш Gradle + встроенный Docker для Testcontainers) запускает `./gradlew ktlintCheck detekt test` в рабочем каталоге `backend/`.
