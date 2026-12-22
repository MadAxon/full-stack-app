# 02. Спецификация REST API

Базовый префикс: `/api/v1`  
Формат данных: `application/json; charset=utf-8` (кроме загрузки CSV — `multipart/form-data`).  
Денежные суммы во всех запросах и ответах JSON передаются строго как decimal-строки с 2 знаками после точки (например, `"1250.00"`) и маппятся в `BigDecimal`.

---

## 1. Общие правила и заголовки

### 1.1. Авторизация (`Authorization: Bearer <token>`)
- **Публичные эндпоинты** (доступны без токена):
  - `POST /api/v1/auth/login`
  - `POST /api/v1/auth/register`
  - `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`
  - `/actuator/health`
- Все остальные эндпоинты `/api/v1/**` требуют заголовок `Authorization: Bearer <jwt>`.
- Если заголовок отсутствует, имеет неверный формат или токен невалиден/просрочен -> `401 Unauthorized` (`UNAUTHORIZED` / `INVALID_TOKEN`).
- Идентификатор `userId` извлекается из JWT-токена (`SecurityContextHolder`). Любой ресурс (`accountId`, `categoryId`, `transactionId`, `ruleId`) проверяется на принадлежность текущему `user_id`. При попытке обратиться к чужому ресурсу возвращается `404 Not Found`.

### 1.2. Единый формат ошибок (RFC 7807 / ErrorResponse)

```json
{
  "code": "VALIDATION_ERROR",
  "message": "Сумма операции должна быть больше 0",
  "timestamp": "2026-12-16T12:15:00Z",
  "details": [
    { "field": "amount", "reason": "must be greater than 0.00" }
  ]
}
```

Стандартные HTTP-коды:
- `200 OK` / `201 Created` / `204 No Content`
- `400 Bad Request` — ошибки валидации полей, некорректный CSV-формат, несовместимый тип категории.
- `401 Unauthorized` — неверный логин/пароль (`INVALID_CREDENTIALS`), отсутствует или невалиден JWT (`UNAUTHORIZED` / `INVALID_TOKEN`).
- `404 Not Found` — сущность не найдена в рамках текущего пользователя.
- `409 Conflict` — занятый логин при регистрации (`USERNAME_ALREADY_EXISTS`), конфликт уникальности имени счёта/категории, попытка удалить счёт с операциями, попытка удалить системную категорию.
- `413 Payload Too Large` — размер CSV-файла превышает лимит (`5 MB`).

### 1.3. Живая документация API (Swagger UI / OpenAPI)

- Интерактивная страница Swagger UI доступна без авторизации по адресу `http://localhost:8080/swagger-ui.html` (спецификация OpenAPI 3 JSON: `http://localhost:8080/v3/api-docs`).
- В Swagger UI настроена схема безопасности `bearerAuth` (`HTTP Bearer`, формат `JWT`). Для вызова защищённых эндпоинтов достаточно выполнить `POST /api/v1/auth/login` (например, с предзагруженным демо-аккаунтом `demo` / `demo1234`) и вставить полученный `accessToken` в кнопку **Authorize**.

---

## 2. Эндпоинты

### 2.1. Аутентификация (`/auth`)

- **`POST /api/v1/auth/login`** (публичный)
  - Запрос:
    ```json
    {
      "username": "demo",
      "password": "demo1234"
    }
    ```
  - Ответ `200 OK` (`AuthResponse`):
    ```json
    {
      "accessToken": "<jwt>",
      "tokenType": "Bearer",
      "expiresInSeconds": 86400,
      "user": {
        "id": "11111111-1111-1111-1111-111111111111",
        "username": "demo",
        "displayName": "Основной (Демо)",
        "currency": "RUB"
      }
    }
    ```
  - Неверный логин или пароль -> `401 Unauthorized` (`INVALID_CREDENTIALS`).

- **`POST /api/v1/auth/register`** (публичный)
  - Создаёт нового пользователя (`username` 3–60 символов `[a-zA-Z0-9._-]`, `password` от 6 символов, `displayName` опционально — по умолчанию равен `username`) и системные fallback-категории `"Прочее"` и `"Прочие доходы"`.
  - Запрос:
    ```json
    {
      "username": "ivan",
      "password": "secret123",
      "displayName": "Иван"
    }
    ```
  - Ответ `201 Created`: `AuthResponse`.
  - Логин уже занят -> `409 Conflict` (`USERNAME_ALREADY_EXISTS`).

- **`GET /api/v1/auth/me`** (требует Bearer JWT)
  - Возвращает данные текущего авторизованного пользователя.
  - Ответ `200 OK` (`UserDto`):
    ```json
    {
      "id": "11111111-1111-1111-1111-111111111111",
      "username": "demo",
      "displayName": "Основной (Демо)",
      "currency": "RUB"
    }
    ```

---

### 2.2. Счета (`/accounts`)

- **`GET /api/v1/accounts`**
  - Возвращает все счета пользователя + агрегированный `totalBalance`.
  - Ответ `200 OK`:
    ```json
    {
      "totalBalance": "184320.50",
      "accounts": [
        {
          "id": "uuid",
          "name": "Основная карта",
          "type": "CARD",
          "balance": "54320.50",
          "createdAt": "2026-07-01T10:00:00Z"
        }
      ]
    }
    ```

- **`POST /api/v1/accounts`**
  - Создаёт новый счёт.
  - Запрос:
    ```json
    {
      "name": "Карта Мир",
      "type": "CARD",
      "initialBalance": "10000.00"
    }
    ```
    (`initialBalance` опционален, по умолчанию `"0.00"`).
  - Ответ `201 Created`: объект `AccountDto`.

- **`PUT /api/v1/accounts/{id}`**
  - Обновляет `name` и `type` (баланс напрямую не редактируется).
  - Ответ `200 OK`: объект `AccountDto`.

- **`DELETE /api/v1/accounts/{id}`**
  - Удаляет счёт, если по нему нет операций (`204 No Content`).
  - Если есть операции -> `409 Conflict` (`ACCOUNT_HAS_TRANSACTIONS`).

---

### 2.3. Категории и Бюджеты (`/categories`, `/budgets`)

- **`GET /api/v1/categories?type=EXPENSE`** (`type` опционален: `INCOME` | `EXPENSE`)
  - Ответ `200 OK`:
    ```json
    [
      {
        "id": "uuid",
        "name": "Продукты",
        "type": "EXPENSE",
        "color": "#4CAF50",
        "icon": "shopping_cart",
        "isSystem": false,
        "monthlyLimit": "25000.00"
      }
    ]
    ```

- **`POST /api/v1/categories`**
  - Запрос:
    ```json
    {
      "name": "Путешествия",
      "type": "EXPENSE",
      "color": "#2196F3",
      "icon": "flight",
      "monthlyLimit": "15000.00"
    }
    ```
    (`monthlyLimit` опционален; допустим только для `EXPENSE`).
  - Ответ `201 Created`: `CategoryDto`.

- **`PUT /api/v1/categories/{id}`**
  - Обновляет `name`, `color`, `icon`, `monthlyLimit`. Для системных категорий (`isSystem = true`) запрещено менять `name` (`400 Bad Request`).
  - Ответ `200 OK`: `CategoryDto`.

- **`PUT /api/v1/categories/{id}/budget`**
  - Выделенный удобный эндпоинт для установки/сброса постоянного месячного лимита.
  - Запрос: `{ "monthlyLimit": "30000.00" }` или `{ "monthlyLimit": null }`.
  - Ответ `200 OK`: `CategoryDto`.

- **`DELETE /api/v1/categories/{id}?reassignToCategoryId=<uuid>`**
  - Запрещено для `isSystem = true` (`409 Conflict` / `SYSTEM_CATEGORY_PROTECTED`).
  - Если к категории привязаны операции и `reassignToCategoryId` не передан -> `409 Conflict` (`CATEGORY_IN_USE`).
  - Если передан `reassignToCategoryId` того же `type` — переносит операции, ссылки расходных долей и правила, затем удаляет категорию (`204 No Content`). Если целевая категория уже есть среди долей одной операции, соответствующие суммы объединяются в одну долю.

- **`GET /api/v1/budgets?month=2026-12&includeUnbudgeted=false`**
  - `month` формат `YYYY-MM` (по умолчанию — текущий месяц сервера).
  - `totalSpent`: общая сумма `amount` родительских операций `EXPENSE` за период, каждая операция считается один раз. Она не зависит от `includeUnbudgeted`; при `includeUnbudgeted=false` сумма `spent` в возвращённых пунктах может быть меньше `totalSpent`, потому что категории без лимита не возвращаются.
    ```json
    {
      "month": "2026-12",
      "totalLimit": "96000.00",
      "totalSpent": "64200.00",
      "items": [
        {
          "categoryId": "uuid",
          "categoryName": "Продукты",
          "color": "#4CAF50",
          "icon": "shopping_cart",
          "monthlyLimit": "25000.00",
          "spent": "21500.00",
          "remaining": "3500.00",
          "percentUsed": 86.0,
          "status": "WARNING"
        }
      ]
    }
    ```

---

### 2.4. Правила автокатегоризации (`/category-rules`)

- **`GET /api/v1/category-rules`**
  - Возвращает список правил пользователя, отсортированный по `priority ASC, createdAt ASC`.
  - Ответ `200 OK`: массив `CategoryRuleDto` (`id`, `categoryId`, `categoryName`, `keyword`, `direction`, `priority`).

- **`POST /api/v1/category-rules`**
  - Запрос:
    ```json
    {
      "categoryId": "uuid",
      "keyword": "вкусвилл",
      "direction": "EXPENSE",
      "priority": 100
    }
    ```
  - Ответ `201 Created`: `CategoryRuleDto`.

- **`PUT /api/v1/category-rules/{id}`** — обновление `categoryId`, `keyword`, `direction`, `priority`.
- **`DELETE /api/v1/category-rules/{id}`** — удаление (`204 No Content`).

---

### 2.5. Операции (`/transactions`)

- **`GET /api/v1/transactions`**
  - Параметры фильтрации и пагинации:
    - `accountId` (UUID, опц. — ищет где `account_id = :id OR target_account_id = :id`)
    - `categoryId` (UUID, опц. — для `EXPENSE` ищет родительские операции, имеющие долю в этой категории; для `INCOME` — операцию с этой категорией)
    - `type` (`INCOME` | `EXPENSE` | `TRANSFER`, опц.)
    - `dateFrom` (`YYYY-MM-DD`, опц.)
    - `dateTo` (`YYYY-MM-DD`, опц.)
    - `search` (строка, регистронезависимый поиск по `description`, опц.)
    - `page` (int, по умолчанию `0`), `size` (int, по умолчанию `50`, макс `200`)
  - Ответ `200 OK`:
    ```json
    {
      "items": [
        {
          "id": "uuid",
          "type": "EXPENSE",
          "accountId": "uuid",
          "accountName": "Основная карта",
          "targetAccountId": null,
          "targetAccountName": null,
          "categoryId": null,
          "categoryName": null,
          "categoryColor": null,
          "categoryIcon": null,
          "allocations": [
            { "categoryId": "uuid-products", "categoryName": "Продукты", "categoryColor": "#4CAF50", "categoryIcon": "shopping_cart", "amount": "2000.00" },
            { "categoryId": "uuid-home", "categoryName": "Дом", "categoryColor": "#795548", "categoryIcon": "home", "amount": "1000.00" }
          ],
          "amount": "3000.00",
          "occurredOn": "2026-09-10",
          "description": "Кофе",
          "source": "CSV_IMPORT",
          "createdAt": "2026-09-10T14:20:00Z"
        }
      ],
      "page": 0,
      "size": 50,
      "totalElements": 234,
      "totalPages": 5
    }
    ```

- **`POST /api/v1/transactions`**
  - Запрос расхода с распределением:
    ```json
    {
      "type": "EXPENSE",
      "accountId": "uuid",
      "allocations": [
        { "categoryId": "uuid-products", "amount": "2000.00" },
        { "categoryId": "uuid-home", "amount": "1000.00" }
      ],
      "amount": "3000.00",
      "occurredOn": "2026-12-16",
      "description": "Покупки по чеку"
    }
    ```
  - Для совместимости старые клиенты могут вместо `allocations` передавать `categoryId`; он означает одну долю на полную сумму операции. Одновременная передача `categoryId` и `allocations` отклоняется с `400 Bad Request`.
  - Для `INCOME` остаётся обязательным один `categoryId` на всю сумму операции:
    ```json
    { "type": "INCOME", "accountId": "uuid", "categoryId": "uuid-income", "amount": "75000.00", "occurredOn": "2026-12-16", "description": "Зарплата" }
    ```
  - Для `TRANSFER` указываются `targetAccountId` без категории и долей:
    ```json
    { "type": "TRANSFER", "accountId": "uuid-source", "targetAccountId": "uuid-target", "amount": "5000.00", "occurredOn": "2026-12-16", "description": "Перевод между счетами" }
    ```
  - Ответ при `EXPENSE` всегда возвращает `allocations`. Legacy-поля `categoryId`, `categoryName`, `categoryColor`, `categoryIcon` заполняются при одной расходной доле и для прежнего `INCOME`; при нескольких долях расхода равны `null`. У `TRANSFER` категория и `allocations` отсутствуют.

- **`PUT /api/v1/transactions/{id}`**
  - Полное обновление полей операции с атомарным пересчётом балансов затронутых счетов (включая смену типа/счёта) и атомарной заменой списка долей.
  - При `EXPENSE` запрос принимает `allocations` или legacy `categoryId` по тем же правилам `POST`; сумма долей равна `amount`.
  - Ответ `200 OK`: `TransactionDto` с `allocations` для расхода.

- **`DELETE /api/v1/transactions/{id}`**
  - Удаляет операцию, её доли и откатывает влияние полной суммы операции на баланс(ы) счёта(ов).
  - Ответ `204 No Content`.

**Валидация распределения**:
- Список долей не пуст; суммы всех долей положительны, имеют 2 десятичных знака и в точности суммируются в `amount`; `categoryId` внутри списка не повторяется; категории принадлежат пользователю и имеют тип `EXPENSE`.
- Несовпадение суммы, повтор категории, нулевая/отрицательная доля или пустой список -> `400 Bad Request`; чужая/несуществующая категория -> `404 Not Found`.

---

### 2.6. Импорт CSV (`/imports/csv`)

- **`POST /api/v1/imports/csv`** (`Content-Type: multipart/form-data`)
  - Параметры формы:
    - `accountId` (обязательный form field / query param UUID) — целевой счёт импорта.
    - `file` (обязательный multipart file) — CSV-файл (UTF-8, `;`, `date;amount;description`).
  - Прямой импорт без предпросмотра. Подробная логика в [`03-csv-import.md`](./03-csv-import.md).
  - `importedCount` и `skippedDuplicatesCount` считаются по CSV-строкам и родительским операциям, а не по числу долей. Повторная загрузка стороны существующего перевода считается дубликатом. Повторная загрузка уже распределённого расхода не изменяет сохранённые доли. Правила автосопоставления см. в [`03-csv-import.md`](./03-csv-import.md).
  - Ответ `200 OK`:
    ```json
    {
      "batchId": "uuid",
      "accountId": "uuid",
      "fileName": "statement_2026_09.csv",
      "totalRows": 48,
      "importedCount": 42,
      "skippedDuplicatesCount": 6,
      "autoCategorizedCount": 37,
      "uncategorizedCount": 5,
      "newAccountBalance": "61240.00"
    }
    ```

- **`GET /api/v1/imports`**
  - История загруженных пакетов (`ImportBatchDto[]`), отсортированная по `createdAt DESC`.

---

### 2.7. Отчёт за месяц (`/reports/monthly`)

- **`GET /api/v1/reports/monthly?month=2026-12&accountId=<uuid>`**
  - `month`: `YYYY-MM` (по умолчанию текущий месяц).
  - `accountId`: опциональный фильтр по одному счёту.
  - Сумма категорийного `expenseBreakdown` равна `totalExpense`; каждая родительская расходная операция входит в него ровно один раз, а доли отражаются по своим категориям. `sharePercent` считается от `totalExpense`. `incomeBreakdown` сохраняет сумму операций дохода по единственной категории.
  - Ответ `200 OK`:
    ```json
    {
      "month": "2026-12",
      "accountId": null,
      "totalIncome": "145000.00",
      "totalExpense": "78450.00",
      "netCashflow": "66550.00",
      "transfersTotal": "20000.00",
      "expenseBreakdown": [
        {
          "categoryId": "uuid-housing",
          "categoryName": "Жильё и ЖКХ",
          "color": "#607D8B",
          "icon": "home",
          "amount": "35000.00",
          "sharePercent": 44.6,
          "monthlyLimit": "35000.00",
          "budgetPercentUsed": 100.0
        },
        {
          "categoryId": "uuid-shopping",
          "categoryName": "Покупки и одежда",
          "color": "#9C27B0",
          "icon": "shopping_bag",
          "amount": "43450.00",
          "sharePercent": 55.4,
          "monthlyLimit": "12000.00",
          "budgetPercentUsed": 362.1
        }
      ],
      "incomeBreakdown": [
        {
          "categoryId": "uuid-salary",
          "categoryName": "Зарплата",
          "color": "#4CAF50",
          "icon": "payments",
          "amount": "140000.00",
          "sharePercent": 96.6,
          "monthlyLimit": null,
          "budgetPercentUsed": null
        },
        {
          "categoryId": "uuid-other-income",
          "categoryName": "Прочие доходы",
          "color": "#607D8B",
          "icon": "payments",
          "amount": "5000.00",
          "sharePercent": 3.4,
          "monthlyLimit": null,
          "budgetPercentUsed": null
        }
      ]
    }
    ```
