CREATE FUNCTION validate_expense_allocation_parent(target_transaction_id UUID) RETURNS VOID AS $$
DECLARE
    transaction_type VARCHAR(20);
    transaction_amount NUMERIC(19, 2);
    transaction_user_id UUID;
    allocation_count BIGINT;
    allocation_total NUMERIC(19, 2);
    invalid_category_count BIGINT;
BEGIN
    SELECT type, amount, user_id
    INTO transaction_type, transaction_amount, transaction_user_id
    FROM transactions
    WHERE id = target_transaction_id;

    IF NOT FOUND THEN
        RETURN;
    END IF;

    SELECT COUNT(*), COALESCE(SUM(amount), 0.00)
    INTO allocation_count, allocation_total
    FROM expense_allocations
    WHERE transaction_id = target_transaction_id;

    IF transaction_type = 'EXPENSE' THEN
        IF allocation_count = 0 OR allocation_total <> transaction_amount THEN
            RAISE EXCEPTION 'Expense transaction % must have positive allocations summing to its amount',
                target_transaction_id;
        END IF;
        SELECT COUNT(*)
        INTO invalid_category_count
        FROM expense_allocations ea
        JOIN categories c ON c.id = ea.category_id
        WHERE ea.transaction_id = target_transaction_id
          AND (c.user_id <> transaction_user_id OR c.type <> 'EXPENSE');
        IF invalid_category_count <> 0 THEN
            RAISE EXCEPTION 'Expense transaction % must reference expense categories owned by the same user',
                target_transaction_id;
        END IF;
    ELSIF allocation_count <> 0 THEN
        RAISE EXCEPTION 'Non-expense transaction % cannot have expense allocations', target_transaction_id;
    END IF;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION enforce_expense_allocation_integrity() RETURNS TRIGGER AS $$
DECLARE
    affected_transaction_ids UUID[];
    affected_transaction_id UUID;
BEGIN
    IF TG_TABLE_NAME = 'transactions' THEN
        IF TG_OP = 'DELETE' THEN
            affected_transaction_ids := ARRAY[OLD.id];
        ELSE
            affected_transaction_ids := ARRAY[NEW.id];
        END IF;
    ELSIF TG_OP = 'DELETE' THEN
        affected_transaction_ids := ARRAY[OLD.transaction_id];
    ELSIF TG_OP = 'UPDATE' THEN
        affected_transaction_ids := ARRAY[OLD.transaction_id, NEW.transaction_id];
    ELSE
        affected_transaction_ids := ARRAY[NEW.transaction_id];
    END IF;

    FOREACH affected_transaction_id IN ARRAY affected_transaction_ids LOOP
        PERFORM validate_expense_allocation_parent(affected_transaction_id);
    END LOOP;

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;
