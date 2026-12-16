# 02. Спецификация REST API

Базовый префикс: `/api/v1`  
Формат данных: `application/json; charset=utf-8` (кроме загрузки CSV — `multipart/form-data`).  
Денежные суммы в JSON передаются как числа/строки с двумя знаками после запятой (сериализуются как JSON number или decimal string — в спецификации фиксируем **JSON string с 2 знаками**, например `"1250.00"`, либо BigDecimal number; **решение: строковое представление или BigDecimal в JSON? Фиксируем JSON number с точностью 2 знака / `BigDecimal`** — на стороне Kotlin `kotlinx.serialization` + Spring Jackson удобно принимать и отдавать числа `Double`/`BigDecimal` или строки; чтобы избежать потерь точности IEEE-754 на клиенте, **фиксируем строковое decimal-представление `"1250.00"`** в JSON, которое на Android маппится напрямую в `BigDecimal` через кастомный сериализатор).

---

## 1. Общие правила и заголовки

### 1.1. Выбор профиля (`X-Profile-Id`)
- Эндпоинт `GET /api/v1/profiles` доступен **без** заголовка `X-Profile-Id`.
- Все остальные эндпоинты требуют заголовок `X-Profile-Id: <uuid>`.
- Если заголовок отсутствует или некорректен -> `400 Bad Request` (`MISSING_PROFILE_HEADER` / `INVALID_UUID`).
- Если профиль не найден -> `404 Not Found` (`PROFILE_NOT_FOUND`).
- Любой ресурс (`accountId`, `categoryId`, `transactionId`, `ruleId`) проверяется на принадлежность текущему `profile_id`. При попытке обратиться к чужому ресурсу возвращается `404 Not Found`.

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
- `404 Not Found` — профиль или сущность не найдены в рамках профиля.
- `409 Conflict` — конфликт уникальности имени счёта/категории, попытка удалить счёт с операциями, попытка удалить системную категорию.
- `413 Payload Too Large` — размер CSV-файла превышает лимит (`5 MB`).

---

## 2. Эндпоинты

### 2.1. Профили (`/profiles`)

- **`GET /api/v1/profiles`**
  - Возвращает список локальных профилей.
  - Ответ `200 OK`:
    ```json
    [
      {
        "id": "11111111-1111-1111-1111-111111111111",
        "name": "Основной (Демо)",
        "currency": "RUB"
      },
      {
        "id": "22222222-2222-2222-2222-222222222222",
        "name": "Чистый профиль",
        "currency": "RUB"
      }
    ]
    ```

---

### 2.2. Счета (`/accounts`)

- **`GET /api/v1/accounts`**
  - Возвращает все счета профиля + агрегированный `totalBalance`.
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
  - Если передан `reassignToCategoryId` того же `type` -> переносит операции и правила, затем удаляет категорию (`204 No Content`).

- **`GET /api/v1/budgets?month=2026-12&includeUnbudgeted=false`**
  - `month` формат `YYYY-MM` (по умолчанию — текущий месяц сервера).
  - Возвращает сводку выполнения постоянного месячного бюджета за указанный месяц:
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
  - Возвращает список правил профиля, отсортированный по `priority ASC, createdAt ASC`.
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
    - `categoryId` (UUID, опц.)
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
          "categoryId": "uuid",
          "categoryName": "Кафе и рестораны",
          "categoryColor": "#FF9800",
          "categoryIcon": "coffee",
          "amount": "180.00",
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
  - Запрос (для `INCOME` / `EXPENSE`):
    ```json
    {
      "type": "EXPENSE",
      "accountId": "uuid",
      "categoryId": "uuid",
      "amount": "450.00",
      "occurredOn": "2026-12-16",
      "description": "Обед"
    }
    ```
  - Запрос (для `TRANSFER`):
    ```json
    {
      "type": "TRANSFER",
      "accountId": "uuid-from",
      "targetAccountId": "uuid-to",
      "amount": "10000.00",
      "occurredOn": "2026-12-16",
      "description": "Перевод на накопительный"
    }
    ```
  - Ответ `201 Created`: `TransactionDto`.

- **`PUT /api/v1/transactions/{id}`**
  - Полное обновление полей операции с атомарным пересчётом балансов затронутых счетов (включая случай смены типа/счёта).
  - Ответ `200 OK`: `TransactionDto`.

- **`DELETE /api/v1/transactions/{id}`**
  - Удаляет операцию и откатывает её влияние на баланс(ы) счёта(ов).
  - Ответ `204 No Content`.

---

### 2.6. Импорт CSV (`/imports/csv`)

- **`POST /api/v1/imports/csv`** (`Content-Type: multipart/form-data`)
  - Параметры формы:
    - `accountId` (обязательный form field / query param UUID) — целевой счёт импорта.
    - `file` (обязательный multipart file) — CSV-файл (UTF-8, `;`, `date;amount;description`).
  - Прямой импорт без предпросмотра. Подробная логика в [`03-csv-import.md`](./03-csv-import.md).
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
          "categoryId": "uuid",
          "categoryName": "Жильё и ЖКХ",
          "color": "#607D8B",
          "icon": "home",
          "amount": "35000.00",
          "sharePercent": 44.6,
          "monthlyLimit": "35000.00",
          "budgetPercentUsed": 100.0
        }
      ],
      "incomeBreakdown": [
        {
          "categoryId": "uuid",
          "categoryName": "Зарплата",
          "color": "#4CAF50",
          "icon": "payments",
          "amount": "140000.00",
          "sharePercent": 96.6,
          "monthlyLimit": null,
          "budgetPercentUsed": null
        }
      ]
    }
    ```
