ALTER TABLE technical_resource ADD COLUMN rich_body jsonb
    CHECK (rich_body IS NULL OR jsonb_typeof(rich_body) = 'array');
