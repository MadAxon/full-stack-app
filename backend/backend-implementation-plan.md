
1. **Этап 1. Схема БД и Flyway-миграция (`db/migration`)**
   - Создать `V1__init_schema.sql` по [`01-domain-and-database.md`](file:///c:/Users/rusgo/.gemini/antigravity/scratch/full-stack-app/specs/01-domain-and-database.md): таблицы `users`, `accounts`, `categories`, `category_rules`, `import_batches`, `transactions`, `CHECK`-ограничения (`RUB`, `amount > 0`, `chk_category_limit_only_expense`, `chk_tx_transfer_integrity`), уникальные регистронезависимые индексы и индексы для выборок и дедупликации.
   - Убедиться, что [`ApplicationContextIntegrationTest`](file:///c:/Users/rusgo/.gemini/antigravity/scratch/full-stack-app/backend/src/test/kotlin/com/finapp/ApplicationContextIntegrationTest.kt) успешно применяет миграцию в Testcontainers PostgreSQL.

2. **Этап 2. Общая инфраструктура API, обработка ошибок и сериализация (`common`, `config`)**
   - Реализовать `common/ApiException.kt` и `common/GlobalExceptionHandler.kt` (`@RestControllerAdvice` → единый `ErrorResponse` для кодов `400`, `401`, `404`, `409`, `413` по [`02-api-contract.md`](file:///c:/Users/rusgo/.gemini/antigravity/scratch/full-stack-app/specs/02-api-contract.md)).
   - Реализовать `config/WebConfig.kt` (CORS и Jackson-сериализатор/десериализатор `BigDecimal` с `scale = 2`, `HALF_UP` в формате `"1250.00"`).
   - Реализовать `config/OpenApiConfig.kt` (Swagger UI `/swagger-ui.html`, схема `bearerAuth` HTTP Bearer JWT, подсказка `demo` / `demo1234`).

3. **Этап 3. Аутентификация, JWT-безопасность и изоляция `user_id` (`auth`, `config`)**
   - Добавить `UserEntity.kt`, `UserRepository.kt` (явная вставка нового `UUID` через `JdbcAggregateTemplate.insert(...)` / `JdbcClient`), `JwtService.kt` (`HMAC-SHA256`, TTL `86400`).
   - Настроить `config/JwtAuthenticationFilter.kt` и `config/SecurityConfig.kt` (`STATELESS`, `BCryptPasswordEncoder`, публичные пути `/api/v1/auth/{login,register}`, `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`, `/actuator/health`, JSON `401` через `AuthenticationEntryPoint`).
   - Реализовать `AuthService.kt` и `AuthController.kt` (`POST /api/v1/auth/login`, `POST /api/v1/auth/register` с созданием системных категорий `"Прочее"` и `"Прочие доходы"`, `GET /api/v1/auth/me`).
   - Покрыть тестами `AuthIntegrationTest`.

4. **Этап 4. Счета, категории и правила автокатегоризации (`account`, `category`)**
   - Модуль `account` (`AccountEntity`, `AccountRepository`, `AccountService`, `AccountController`): `GET /api/v1/accounts` (включая `totalBalance`), `POST /api/v1/accounts`, `PUT /api/v1/accounts/{id}` (только `name` и `type`), `DELETE /api/v1/accounts/{id}` (`409 ACCOUNT_HAS_TRANSACTIONS` при наличии операций).
   - Модуль `category` (`CategoryEntity`, `CategoryRuleEntity`, репозитории, `CategoryService`, `CategoryController`):
     - CRUD `/api/v1/categories` + `PUT /api/v1/categories/{id}/budget` (лимит только для `EXPENSE`, защита `isSystem = true` от удаления/переименования, перенос операций и правил через `reassignToCategoryId`).
     - CRUD `/api/v1/category-rules` (проверка совпадения `direction` и `category.type`, сортировка `priority ASC, createdAt ASC`).
   - Обеспечить строгую изоляцию по `user_id` (чужой ресурс → `404`).

5. **Этап 5. Операции и атомарное управление балансами (`transaction`)**
   - Реализовать `TransactionEntity.kt`, `TransactionRepository.kt` (динамическая фильтрация `accountId`, `categoryId`, `type`, `dateFrom`, `dateTo`, `search` и пагинация через `JdbcClient`), `TransactionService.kt`, `TransactionController.kt`.
   - Эндпоинты `GET`, `POST`, `PUT`, `DELETE` `/api/v1/transactions` в `@Transactional` с блокировкой счетов `SELECT id FROM accounts WHERE id IN (:ids) AND user_id = :userId ORDER BY id FOR UPDATE` и атомарным `UPDATE accounts SET balance = balance + :delta`.
   - Покрыть тестами `TransactionBalanceIntegrationTest` (включая `TRANSFER`, редактирование с изменением типа/счёта и изоляцию пользователей).

6. **Этап 6. Импорт банковской выписки из CSV (`csvimport`)**
   - Реализовать `CsvStatementParser.kt` (`commons-csv`, UTF-8 с удалением BOM, `;`, RFC 4180 кавычки, заголовок `date;amount;description`, атомарная валидация с `lineNumber`).
   - Реализовать `ImportBatchEntity.kt`, `ImportBatchRepository.kt`, `CsvImportService.kt`, `CsvImportController.kt` (`POST /api/v1/imports/csv`, `GET /api/v1/imports`) по [`03-csv-import.md`](file:///c:/Users/rusgo/.gemini/antigravity/scratch/full-stack-app/specs/03-csv-import.md): блокировка целевого счёта `FOR UPDATE`, мультимножественная дедупликация (`Multiset Count Diff`), автокатегоризация с fallback в `"Прочее"` / `"Прочие доходы"`, запись `import_batches`, пакетная вставка операций и обновление баланса.
   - Покрыть unit-тестами (`CsvStatementParserTest`, `CategoryAutoMatcherTest`) и интеграционным тестом `CsvDeduplicationIntegrationTest`.

7. **Этап 7. Бюджеты и месячные отчёты (`category`, `report`)**
   - Реализовать `category/BudgetService.kt` и `GET /api/v1/budgets?month=YYYY-MM&includeUnbudgeted=...` в `CategoryController.kt` (`spent`, `remaining`, `percentUsed` с `HALF_UP`, статусы `OK` / `WARNING` / `EXCEEDED`, исключение `TRANSFER`).
   - Реализовать `report/MonthlyReportService.kt` и `report/ReportController.kt` (`GET /api/v1/reports/monthly?month=YYYY-MM&accountId=...`: `totalIncome`, `totalExpense`, `netCashflow`, `transfersTotal`, `expenseBreakdown`, `incomeBreakdown`, `sharePercent`, `budgetPercentUsed` через `JdbcClient`).
   - Покрыть тестами `BudgetAndReportIntegrationTest`.

8. **Этап 8. Идемпотентный сидинг и финальная приёмка (`auth`, Docker Compose)**
   - Реализовать `auth/SeedDataInitializer.kt` (при пустой таблице `users` и `finapp.seed.enabled=true`): создание `demo` / `demo1234` (3 счёта, категории с лимитами, правила, `>= 220` операций за 6 месяцев на `Random(42)` с согласованными балансами) и `clean` / `clean1234` (только системные fallback-категории).
   - Покрыть тестами `SeedDataIntegrationTest`.
   - Выполнить финальную проверку: `.\gradlew.bat ktlintCheck detekt test` и `docker compose up --build` в `backend/` (доступность `/swagger-ui.html`, `/actuator/health` и сохранность данных в томе `finapp_pg_data`).