# 01. Доменная модель и база данных

## 1. Доменные сущности и бизнес-правила

### 1.1. Пользователь (`User`)
Учётная запись пользователя с авторизацией по паролю. Вся изоляция данных строится по `user_id`.
- `id`: `UUID` (первичный ключ).
- `username`: `VARCHAR(60)` (логин; уникальное без учёта регистра, 3–60 символов `[a-zA-Z0-9._-]`, например `"demo"`, `"clean"`).
- `displayName`: `VARCHAR(100)` (отображаемое имя, не пустое, например `"Основной (Демо)"`, `"Чистый профиль"`).
- `passwordHash`: `VARCHAR(255)` (BCrypt-хэш пароля; никогда не возвращается в API).
- `currency`: `CHAR(3)`, фиксированное значение `"RUB"` (единая базовая валюта приложения).
- `createdAt`: `TIMESTAMPTZ`.

**Правило инициализации и регистрации**:
- При первом запуске (если таблица `users` пуста) `SeedDataInitializer` идемпотентно создаёт 2 пользователей с детерминированными UUID (данные сохраняются в PostgreSQL и переживают перезапуски):
  - **Пользователь `demo`** (`11111111-1111-1111-1111-111111111111`, пароль `demo1234`) — заполнен счетами, категориями, правилами, бюджетами и **`>= 220` операциями за последние 6 месяцев**.
  - **Пользователь `clean`** (`22222222-2222-2222-2222-222222222222`, пароль `clean1234`) — чистый аккаунт (0 счетов, 0 операций, 0 бюджетов; содержит только системные fallback-категории `"Прочее"` и `"Прочие доходы"` — см. раздел 4).
- При самостоятельной регистрации (`POST /api/v1/auth/register`) новому пользователю в той же транзакции автоматически создаются обе системные fallback-категории (`"Прочее"` и `"Прочие доходы"`).

---

### 1.2. Счёт (`Account`)
Финансовый счёт внутри учётной записи пользователя.
- `id`: `UUID`.
- `userId`: `UUID` -> `users(id)`.
- `name`: `VARCHAR(100)` (уникальное в рамках `user_id` без учёта регистра).
- `type`: enum `AccountType`:
  - `CARD` — дебетовая карта
  - `CASH` — наличные
  - `SAVINGS` — накопительный счёт / вклад
  - `CREDIT` — кредитная карта (допускает отрицательный баланс)
- `balance`: `NUMERIC(19, 2)` — текущий баланс счёта в `RUB`.
- `createdAt`: `TIMESTAMPTZ`.

**Инварианты счетов**:
- Начальный баланс при создании счёта задаётся напрямую в `balance` (по умолчанию `0.00`).
- Изменение `balance` происходит **только** через:
  1. Создание/изменение/удаление операции или импорт CSV (атомарно в одной SQL-транзакции с записью в `transactions`).
  2. Явную корректировку/создание счёта (редактирование счёта меняет только `name` и `type`; прямое изменение баланса возможно только через создание корректирующей операции или явное указание начального баланса при создании, чтобы история операций сходилась с балансом).
- Удаление счёта:
  - Если у счёта есть хотя бы одна операция (в `account_id` или `target_account_id`), удаление запрещено с ошибкой `409 Conflict` (`ACCOUNT_HAS_TRANSACTIONS`). Если операций нет — счёт удаляется физически.

---

### 1.3. Категория (`Category`) и Постоянный месячный бюджет
Плоский список категорий пользователя.
- `id`: `UUID`.
- `userId`: `UUID` -> `users(id)`.
- `name`: `VARCHAR(80)` (уникальное в рамках `(user_id, type)` без учёта регистра).
- `type`: enum `CategoryType`: `INCOME` | `EXPENSE`.
- `color`: `VARCHAR(7)` — HEX-цвет для UI и диаграмм (например, `#4CAF50`).
- `icon`: `VARCHAR(50)` — строковый идентификатор иконки Material (например, `shopping_cart`, `restaurant`).
- `isSystem`: `BOOLEAN` — системная категория (`true` для `"Прочее"` (`EXPENSE`) и `"Прочие доходы"` (`INCOME`)).
- `monthlyLimit`: `NUMERIC(19, 2)` nullable — **единый постоянный месячный лимит бюджета** на категорию:
  - Применимо только для `type = EXPENSE` (для `INCOME` всегда `NULL`, при попытке задать не-`NULL` для `INCOME` возвращается `400 Bad Request`).
  - Значение `NULL` означает, что бюджет для данной категории не установлен.
  - Если задано (`> 0.00`), действует автоматически для любого выбранного месяца `YYYY-MM` до момента изменения/сброса.
- `createdAt`: `TIMESTAMPTZ`.

**Инварианты категорий**:
- Системные категории (`is_system = true`) нельзя удалить (`409 Conflict` / `SYSTEM_CATEGORY_PROTECTED`) или переименовать (`400 Bad Request`).
- При удалении обычной категории, на которую ссылаются операции/доли: без `reassignToCategoryId` возвращается `409 Conflict` (`CATEGORY_IN_USE`); с `reassignToCategoryId` того же `type` ссылки и правила атомарно переносятся, после чего категория удаляется. При переносе расходной доли в категорию, которая уже есть среди долей этой операции, суммы объединяются в одну долю, сохраняя общую сумму операции.

---

### 1.4. Правило автокатегоризации (`CategoryRule`)
Правило автоматического сопоставления описания банковской выписки с категорией при CSV-импорте.
- `id`: `UUID`.
- `userId`: `UUID` -> `users(id)`.
- `categoryId`: `UUID` -> `categories(id)` (при удалении категории правила удаляются каскадно `ON DELETE CASCADE`).
- `keyword`: `VARCHAR(120)` (не пустая строка; сопоставление регистронезависимое, вхождение подстроки в `description`).
- `direction`: enum `RuleDirection`: `EXPENSE` | `INCOME` (должно совпадать с `category.type`, валидируется на бэкенде; позволяет отдельно классифицировать списания и поступления, например слово `"Перевод"` или `"Возврат"`).
- `priority`: `INTEGER` (меньше число = выше приоритет; по умолчанию `100`).
- `createdAt`: `TIMESTAMPTZ`.

---

### 1.5. Операция (`Transaction`)
Единица движения средств.
- `id`: `UUID`.
- `userId`: `UUID` -> `users(id)`.
- `type`: enum `TransactionType`: `INCOME` | `EXPENSE` | `TRANSFER`.
- `accountId`: `UUID` -> `accounts(id)` — основной счёт (для `INCOME` — куда зачислено; для `EXPENSE` — откуда списано; для `TRANSFER` — **счёт списания**).
- `targetAccountId`: `UUID` nullable -> `accounts(id)` — **счёт зачисления** (обязателен и не равен `accountId` при `type = TRANSFER`; строго `NULL` при `INCOME` и `EXPENSE`).
- `categoryId`: legacy `UUID` nullable -> `categories(id)` — для `INCOME` обязателен и содержит единственную категорию; для `EXPENSE` допустим только как совместимое представление единственной доли; строго `NULL` при `TRANSFER`. Каноническое представление расходных категорий — `expenseAllocations`.
- `expenseAllocations` (в REST API поле `allocations`): список долей `ExpenseAllocation` только для `EXPENSE`; минимум одна доля. Каждая доля содержит `categoryId` и положительный `amount` с точностью 2 знака.
- `amount`: `NUMERIC(19, 2)` — строго положительная величина (`> 0.00`), полная сумма операции. Знак операции определяется полем `type`; сумма долей расхода не создаёт дополнительного влияния на баланс.
- `occurredOn`: `DATE` — дата операции в локальном календарном представлении (`YYYY-MM-DD`, соответствует формату даты в CSV).
- `description`: `VARCHAR(500)` — описание / комментарий (может быть пустым для ручных операций, но хранится как `""` или trimmed строка).
- `source`: enum `TransactionSource`: `MANUAL` | `CSV_IMPORT`.
- `importBatchId`: `UUID` nullable -> `import_batches(id)`.
- `createdAt`: `TIMESTAMPTZ`.
- `updatedAt`: `TIMESTAMPTZ`.

**Инварианты распределения расходов**:
- Для `EXPENSE` сумма `expenseAllocations.amount` **строго равна** `Transaction.amount` после нормализации обеих величин до `scale = 2`; каждая доля строго `> 0.00`.
- В одной операции `categoryId` не может повторяться; все категории принадлежат тому же `user_id` и имеют `type = EXPENSE`.
- Для `INCOME` сохраняется ровно одна категория на полную сумму операции; `expenseAllocations` отсутствует. Для `TRANSFER` отсутствуют и `categoryId`, и доли.
- При отсутствии `expenseAllocations` в legacy-запросе `categoryId` преобразуется в одну долю на всю `amount`. Одновременная передача legacy `categoryId` и списка долей запрещена как неоднозначная.
- Создание, изменение и удаление операции вместе с её долями выполняются атомарно.

**Влияние операций на баланс счёта**:
- `INCOME`: `account.balance += amount`
- `EXPENSE`: `account.balance -= amount`
- `TRANSFER`: `account.balance -= amount`, `targetAccount.balance += amount`

При редактировании или удалении операции в одной транзакции сначала откатывается старое влияние на балансы, затем (при редактировании) применяется новое.

---

### 1.6. Доля расхода (`ExpenseAllocation`)

Распределение одной расходной операции между категориями. Доли не являются отдельными движениями денежных средств и не меняют баланс самостоятельно.
- `id`: `UUID`.
- `transactionId`: `UUID` -> `transactions(id)` с `ON DELETE CASCADE`.
- `categoryId`: `UUID` -> `categories(id)` с `ON DELETE RESTRICT`.
- `amount`: `NUMERIC(19, 2)` — положительная доля операции.

**Инварианты долей**:
- Уникальность `(transaction_id, category_id)` — одна категория не повторяется в одной покупке.
- Все доли принадлежат расходной операции и категориям `EXPENSE` того же пользователя.
- Сумма долей обязана совпадать с `transactions.amount`; это проверяется сервисом в одной транзакции либо эквивалентным отложенным механизмом ограничения, так как обычный `CHECK` между таблицами недостаточен.

### 1.7. Пакет импорта (`ImportBatch`)
Журнал импортированных CSV-файлов для аудита и диагностики.
- `id`: `UUID`.
- `userId`: `UUID` -> `users(id)`.
- `accountId`: `UUID` -> `accounts(id)`.
- `fileName`: `VARCHAR(255)`.
- `totalRows`: `INTEGER` — всего валидных строк операций в файле.
- `importedCount`: `INTEGER` — сколько реально вставлено.
- `skippedDuplicatesCount`: `INTEGER` — сколько пропущено как уже существующие.
- `autoCategorizedCount`: `INTEGER` — сколько попало в категорию по правилам (не в fallback).
- `uncategorizedCount`: `INTEGER` — сколько попало в `"Прочее"` / `"Прочие доходы"`.
- `createdAt`: `TIMESTAMPTZ`.

---

## 2. Схема PostgreSQL и миграции Flyway

Все таблицы создаются в схеме `public` через версионированные SQL-миграции Flyway (`clean-disabled = true`, чтобы данные гарантированно переживали перезапуск):
- `V1__init_schema.sql` — исходная схема, содержащая таблицы пользователей, счетов, категорий, операций и пакетов импорта.
- `V2__expense_allocations.sql` — создаёт таблицу `expense_allocations` с полями `transaction_id`, `category_id`, `amount`, уникальностью `(transaction_id, category_id)` и индексом для агрегаций по категории и операции. Существующие `EXPENSE` преобразуются в одну долю по прежней `category_id` на полную сумму `transactions.amount`; `INCOME` сохраняет одну категорию в родительской операции, `TRANSFER` не получает долей. Ограничения и nullable-семантика `transactions.category_id` позволяют расходам с несколькими долями обходиться без единственной родительской категории; поле сохраняется для доходов и совместимости со старыми клиентами. Миграция `V1` не изменяется.
- `V3__expense_allocation_reassignment_integrity.sql` — усиливает отложенную проверку долей: при переносе доли между расходными операциями проверяются инварианты и старой, и новой родительской операции. Миграции `V1` и `V2` не изменяются.

Обычный межтабличный `CHECK` не обеспечивает равенство суммы долей сумме операции. Бэкенд проверяет это равенство в рамках одной транзакции при создании и изменении расходной операции; отложенные constraint-триггеры, созданные миграцией `V2` и усиленные `V3`, дополнительно контролируют наличие долей, равенство их суммы `transactions.amount`, тип операции и принадлежность категорий тому же пользователю, включая обе родительские операции при переносе доли.

### Полный DDL (`V1__init_schema.sql`)

```sql
CREATE TABLE users (
    id            UUID PRIMARY KEY,
    username      VARCHAR(60)  NOT NULL,
    display_name  VARCHAR(100) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    currency      CHAR(3)      NOT NULL DEFAULT 'RUB' CHECK (currency = 'RUB'),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_users_username_ci
    ON users (LOWER(username));

CREATE TABLE accounts (
    id          UUID PRIMARY KEY,
    user_id     UUID           NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name        VARCHAR(100)   NOT NULL,
    type        VARCHAR(20)    NOT NULL CHECK (type IN ('CARD', 'CASH', 'SAVINGS', 'CREDIT')),
    balance     NUMERIC(19, 2) NOT NULL DEFAULT 0.00,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_accounts_user_name_ci
    ON accounts (user_id, LOWER(name));

CREATE TABLE categories (
    id             UUID PRIMARY KEY,
    user_id        UUID           NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name           VARCHAR(80)    NOT NULL,
    type           VARCHAR(20)    NOT NULL CHECK (type IN ('INCOME', 'EXPENSE')),
    color          VARCHAR(7)     NOT NULL,
    icon           VARCHAR(50)    NOT NULL,
    is_system      BOOLEAN        NOT NULL DEFAULT FALSE,
    monthly_limit  NUMERIC(19, 2) NULL CHECK (monthly_limit IS NULL OR monthly_limit > 0),
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT chk_category_limit_only_expense
        CHECK (type = 'EXPENSE' OR monthly_limit IS NULL)
);

CREATE UNIQUE INDEX uq_categories_user_type_name_ci
    ON categories (user_id, type, LOWER(name));

CREATE TABLE category_rules (
    id           UUID PRIMARY KEY,
    user_id      UUID         NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    category_id  UUID         NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
    keyword      VARCHAR(120) NOT NULL,
    direction    VARCHAR(20)  NOT NULL CHECK (direction IN ('INCOME', 'EXPENSE')),
    priority     INTEGER      NOT NULL DEFAULT 100,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_category_rules_user_dir_prio
    ON category_rules (user_id, direction, priority ASC, created_at ASC);

CREATE TABLE import_batches (
    id                       UUID PRIMARY KEY,
    user_id                  UUID         NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    account_id               UUID         NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    file_name                VARCHAR(255) NOT NULL,
    total_rows               INTEGER      NOT NULL,
    imported_count           INTEGER      NOT NULL,
    skipped_duplicates_count INTEGER      NOT NULL,
    auto_categorized_count   INTEGER      NOT NULL,
    uncategorized_count      INTEGER      NOT NULL,
    created_at               TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE transactions (
    id                UUID PRIMARY KEY,
    user_id           UUID           NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type              VARCHAR(20)    NOT NULL CHECK (type IN ('INCOME', 'EXPENSE', 'TRANSFER')),
    account_id        UUID           NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    target_account_id UUID           NULL     REFERENCES accounts(id) ON DELETE RESTRICT,
    category_id       UUID           NULL     REFERENCES categories(id) ON DELETE RESTRICT,
    amount            NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    occurred_on       DATE           NOT NULL,
    description       VARCHAR(500)   NOT NULL DEFAULT '',
    source            VARCHAR(20)    NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MANUAL', 'CSV_IMPORT')),
    import_batch_id   UUID           NULL     REFERENCES import_batches(id) ON DELETE SET NULL,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT chk_tx_transfer_integrity CHECK (
        (type = 'TRANSFER' AND target_account_id IS NOT NULL AND target_account_id <> account_id AND category_id IS NULL)
        OR
        (type IN ('INCOME', 'EXPENSE') AND target_account_id IS NULL AND category_id IS NOT NULL)
    )
);

-- Индексы для быстрых выборок списка операций, месячных отчётов и дедупликации CSV
CREATE INDEX idx_tx_user_date
    ON transactions (user_id, occurred_on DESC, created_at DESC);

CREATE INDEX idx_tx_account_date
    ON transactions (account_id, occurred_on DESC);

CREATE INDEX idx_tx_target_account_date
    ON transactions (target_account_id, occurred_on DESC)
    WHERE target_account_id IS NOT NULL;

CREATE INDEX idx_tx_dedup_lookup
    ON transactions (account_id, occurred_on, type, amount);
```

---

## 3. Расчётная логика отчётов и бюджетов

### 3.1. Месячный бюджет (`GET /api/v1/budgets?month=YYYY-MM`)
- Период: с 1-го по последний день месяца `YYYY-MM` включительно (`occurred_on >= startOfMonth AND occurred_on <= endOfMonth`).
- Выборка: все категории пользователя с `type = 'EXPENSE'`, у которых `monthly_limit IS NOT NULL` (плюс опционально `includeUnbudgeted=true` для отображения категорий без лимита).
- `spent`: сумма `expense_allocations.amount` по данной категории за период `YYYY-MM` по всем счетам пользователя, где родительская операция имеет `type = 'EXPENSE'` (`TRANSFER` не участвуют). Одна покупка может увеличить spent нескольких категорий. `totalSpent` всегда равен сумме полной `amount` родительских операций `EXPENSE` за период, каждая операция считается один раз и значение не зависит от `includeUnbudgeted`. Если `includeUnbudgeted=false`, сумма `spent` возвращённых пунктов может быть меньше `totalSpent`, поскольку категории без лимита исключены; при `includeUnbudgeted=true` сумма долей всех расходных категорий равна `totalSpent`.
- `remaining`: `monthlyLimit - spent` (может быть отрицательным при перерасходе).
- `percentUsed`: `(spent / monthlyLimit) * 100`, округление до 1 знака (`HALF_UP`).
- `status`:
  - `OK`: `percentUsed < 80.0`
  - `WARNING`: `80.0 <= percentUsed <= 100.0`
  - `EXCEEDED`: `percentUsed > 100.0`

### 3.2. Отчёт за месяц (`GET /api/v1/reports/monthly?month=YYYY-MM&accountId=...`)
- При `accountId` фильтр сначала ограничивает родительские операции по `account_id`, затем выбираются их доли; `TRANSFER` не участвуют.
- Метрики верхнего уровня:
  - `totalIncome`: сумма `INCOME` за месяц.
  - `totalExpense`: сумма полной `amount` каждой родительской операции `EXPENSE` за месяц, ровно один раз.
  - `netCashflow`: `totalIncome - totalExpense`.
  - `transfersTotal` (справочно, отдельно от доходов/расходов): сумма `TRANSFER` за месяц (по всем счетам пользователя или где `account_id = :accountId OR target_account_id = :accountId`).
- Разбивка по категориям (`expenseBreakdown` и `incomeBreakdown`):
  - `categoryId`, `categoryName`, `color`, `icon`
  - `amount`: сумма расходных долей `expense_allocations.amount` для категории за месяц (для `incomeBreakdown` — сумма полных операций дохода)
  - `sharePercent`: `(amount / totalByType) * 100` (если `totalByType == 0`, то `0.0`); сумма `expenseBreakdown.amount` обязана равняться `totalExpense`, не умножая расходы на количество долей
  - `monthlyLimit`: `category.monthlyLimit` (для `EXPENSE`, nullable)
  - `budgetPercentUsed`: вычисляется относительно лимита (только при отсутствии фильтра по одному счёту или с пометкой, что бюджет действует на все счета пользователя)
  - Сортировка категорий в разбивке: по убыванию `amount`.

---

## 4. Спецификация предзаполненных данных (Seed Data)

Сидирование выполняется идемпотентным `SeedDataInitializer` при старте бэкенда (если таблица `users` пуста — повторный запуск контейнера или приложения не изменяет существующие данные; можно также предусмотреть свойство `finapp.seed.enabled=true` по умолчанию). Пароли сохраняются в виде `BCrypt`-хэшей через `PasswordEncoder`.

### 4.1. Демо-пользователь: `demo` («Основной (Демо)») — `11111111-1111-1111-1111-111111111111`
- **Учётные данные**: `username = "demo"`, `password = "demo1234"`, `displayName = "Основной (Демо)"`.
- **Счета (3 шт.)**:
  1. `Основная карта` (`CARD`)
  2. `Наличные` (`CASH`)
  3. `Накопительный счёт` (`SAVINGS`)
- **Категории**:
  - Расходные (в т.ч. системная):
    - `Продукты` (лимит `25000.00`)
    - `Кафе и рестораны` (лимит `10000.00`)
    - `Транспорт` (лимит `6000.00`)
    - `Жильё и ЖКХ` (лимит `35000.00`)
    - `Здоровье` (лимит `7000.00`)
    - `Подписки и связь` (лимит `3000.00`)
    - `Покупки и одежда` (лимит `12000.00`)
    - `Развлечения` (лимит `8000.00`)
    - `Прочее` (`is_system = true`, без лимита)
  - Доходные (в т.ч. системная):
    - `Зарплата`
    - `Фриланс / Подработка`
    - `Кэшбэк и проценты`
    - `Прочие доходы` (`is_system = true`)
- **Правила автокатегоризации** (~15–20 правил):
  - `пятерочка`, `магнит`, `перекресток`, `вкусвилл`, `лента` -> `Продукты`
  - `кофе`, `starbucks`, `шоколадница`, `бургер`, `пицца`, `кафе` -> `Кафе и рестораны`
  - `яндекс такси`, `метро`, `аэрофлот`, `ржд`, `азс`, `бензин` -> `Транспорт`
  - `жкх`, `аренда`, `интернет`, `мособл` -> `Жильё и ЖКХ`
  - `аптека`, `клиника`, `стоматолог` -> `Здоровье`
  - `мтс`, `билайн`, `яндекс плюс`, `подписка` -> `Подписки и связь`
  - `ozon`, `wildberries`, `lamoda`, `dns` -> `Покупки и одежда`
  - `кино`, `театр`, `steam` -> `Развлечения`
  - `зарплата`, `аванс` (`INCOME`) -> `Зарплата`
  - `кэшбэк`, `проценты` (`INCOME`) -> `Кэшбэк и проценты`
- **Операции за последние 6 месяцев (`>= 220` операций)**:
  - Генерируются детерминированно (с фиксированным `Random(seed = 42)`) относительно текущей даты на момент сидирования (от `today.minusMonths(5).withDayOfMonth(1)` по `today`):
    - Регулярные ежемесячные поступления: зарплата (2 раза в месяц — аванс и основная часть), ежемесячные проценты на накопительный счёт.
    - Ежемесячные переводы (`TRANSFER`) с `Основная карта` на `Накопительный счёт` и снятие наличных на `Наличные`.
    - Повседневные расходы (~35–40 операций в месяц: продукты, кофе, транспорт, ЖКХ, подписки, аптека, маркетплейсы, развлечения), включая несколько реалистичных ситуаций вроде превышения одного из бюджетов в текущем или прошлом месяце.
  - Балансы всех 3 счетов пересчитываются точно как сумма стартовых балансов + сгенерированных операций, чтобы данные были на 100% согласованы.

### 4.2. Чистый пользователь: `clean` («Чистый профиль») — `22222222-2222-2222-2222-222222222222`
- **Учётные данные**: `username = "clean"`, `password = "clean1234"`, `displayName = "Чистый профиль"`.
- **Счета**: 0 (пусто).
- **Операции**: 0 (пусто).
- **Бюджеты**: все лимиты `NULL`.
- **Категории**: только системные fallback-категории `Прочее` (`EXPENSE`, `is_system = true`) и `Прочие доходы` (`INCOME`, `is_system = true`), чтобы пользователь мог сразу создать первый счёт и импортировать CSV или добавлять свои категории с нуля.
