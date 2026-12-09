ALTER TABLE component
    ADD COLUMN minimum_quantity integer CHECK (minimum_quantity >= 0);

ALTER TABLE stock_movement
    DROP CONSTRAINT stock_movement_kind_check,
    DROP CONSTRAINT stock_movement_quantity_check,
    ADD COLUMN balance_before integer CHECK (balance_before >= 0),
    ADD CONSTRAINT stock_movement_kind_check
        CHECK (kind IN ('RECEIPT', 'USE', 'RETURN', 'DISCARD', 'COUNT')),
    ADD CONSTRAINT stock_movement_quantity_check
        CHECK ((kind = 'COUNT' AND quantity >= 0 AND balance_before IS NOT NULL AND balance_after = quantity)
            OR (kind <> 'COUNT' AND quantity > 0));
