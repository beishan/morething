ALTER TABLE technical_resource
    ADD COLUMN datasheet jsonb,
    ADD COLUMN import_key uuid,
    ADD CONSTRAINT unique_datasheet_import UNIQUE (owner_id, import_key);
