ALTER TABLE manual DROP CONSTRAINT manual_content_check;
ALTER TABLE manual ADD CONSTRAINT manual_content_check CHECK (char_length(content) <= 50000);
ALTER TABLE manual ADD CONSTRAINT manual_scope_key UNIQUE (owner_id, product_id, id);

CREATE TABLE manual_file (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    product_id bigint NOT NULL,
    manual_id bigint NOT NULL,
    storage_key uuid NOT NULL UNIQUE,
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 200),
    media_type text NOT NULL CHECK (media_type IN ('image/jpeg', 'image/png', 'image/webp', 'application/pdf')),
    size_bytes bigint NOT NULL CHECK (size_bytes BETWEEN 1 AND 10485760),
    FOREIGN KEY (owner_id, product_id, manual_id) REFERENCES manual (owner_id, product_id, id)
);

CREATE INDEX manual_file_scope_idx ON manual_file (owner_id, product_id, manual_id, id);
