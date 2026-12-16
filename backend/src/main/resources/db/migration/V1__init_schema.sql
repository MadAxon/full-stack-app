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

-- Indexes for transaction listing filters, monthly reports, and CSV deduplication
CREATE INDEX idx_tx_user_date
    ON transactions (user_id, occurred_on DESC, created_at DESC);

CREATE INDEX idx_tx_account_date
    ON transactions (account_id, occurred_on DESC);

CREATE INDEX idx_tx_target_account_date
    ON transactions (target_account_id, occurred_on DESC)
    WHERE target_account_id IS NOT NULL;

CREATE INDEX idx_tx_dedup_lookup
    ON transactions (account_id, occurred_on, type, amount);
