CREATE TABLE expense_allocations (
    id             UUID PRIMARY KEY,
    transaction_id UUID           NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    category_id    UUID           NOT NULL REFERENCES categories(id) ON DELETE RESTRICT,
    amount         NUMERIC(19, 2) NOT NULL CHECK (amount > 0.00),
    CONSTRAINT uq_expense_allocations_transaction_category UNIQUE (transaction_id, category_id)
);

INSERT INTO expense_allocations (id, transaction_id, category_id, amount)
SELECT gen_random_uuid(), id, category_id, amount
FROM transactions
WHERE type = 'EXPENSE';

CREATE INDEX idx_expense_allocations_category_transaction
    ON expense_allocations (category_id, transaction_id);

ALTER TABLE transactions
    DROP CONSTRAINT chk_tx_transfer_integrity;

ALTER TABLE transactions
    ADD CONSTRAINT chk_tx_transfer_integrity CHECK (
        (type = 'TRANSFER' AND target_account_id IS NOT NULL AND target_account_id <> account_id AND category_id IS NULL)
        OR
        (type = 'INCOME' AND target_account_id IS NULL AND category_id IS NOT NULL)
        OR
        (type = 'EXPENSE' AND target_account_id IS NULL)
    );

CREATE FUNCTION enforce_expense_allocation_integrity() RETURNS TRIGGER AS $$
DECLARE
    affected_transaction_id UUID;
    transaction_type VARCHAR(20);
    transaction_amount NUMERIC(19, 2);
    transaction_user_id UUID;
    allocation_count BIGINT;
    allocation_total NUMERIC(19, 2);
    invalid_category_count BIGINT;
BEGIN
    IF TG_TABLE_NAME = 'transactions' THEN
        IF TG_OP = 'DELETE' THEN
            affected_transaction_id := OLD.id;
        ELSE
            affected_transaction_id := NEW.id;
        END IF;
    ELSE
        IF TG_OP = 'DELETE' THEN
            affected_transaction_id := OLD.transaction_id;
        ELSE
            affected_transaction_id := NEW.transaction_id;
        END IF;
    END IF;

    SELECT type, amount, user_id
    INTO transaction_type, transaction_amount, transaction_user_id
    FROM transactions
    WHERE id = affected_transaction_id;

    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    SELECT COUNT(*), COALESCE(SUM(amount), 0.00)
    INTO allocation_count, allocation_total
    FROM expense_allocations
    WHERE transaction_id = affected_transaction_id;

    IF transaction_type = 'EXPENSE' THEN
        IF allocation_count = 0 OR allocation_total <> transaction_amount THEN
            RAISE EXCEPTION 'Expense transaction % must have positive allocations summing to its amount',
                affected_transaction_id;
        END IF;
        SELECT COUNT(*)
        INTO invalid_category_count
        FROM expense_allocations ea
        JOIN categories c ON c.id = ea.category_id
        WHERE ea.transaction_id = affected_transaction_id
          AND (c.user_id <> transaction_user_id OR c.type <> 'EXPENSE');
        IF invalid_category_count <> 0 THEN
            RAISE EXCEPTION 'Expense transaction % must reference expense categories owned by the same user',
                affected_transaction_id;
        END IF;
    ELSIF allocation_count <> 0 THEN
        RAISE EXCEPTION 'Non-expense transaction % cannot have expense allocations', affected_transaction_id;
    END IF;

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER chk_transaction_expense_allocations
    AFTER INSERT OR UPDATE OR DELETE ON transactions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION enforce_expense_allocation_integrity();

CREATE CONSTRAINT TRIGGER chk_expense_allocation_transaction
    AFTER INSERT OR UPDATE OR DELETE ON expense_allocations
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION enforce_expense_allocation_integrity();

