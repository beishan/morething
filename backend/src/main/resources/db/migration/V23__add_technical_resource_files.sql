CREATE TABLE technical_resource_file (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    resource_id bigint NOT NULL,
    storage_key uuid NOT NULL UNIQUE,
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 200),
    media_type text NOT NULL CHECK (media_type IN
        ('image/jpeg', 'image/png', 'image/webp', 'application/pdf', 'application/octet-stream')),
    size_bytes bigint NOT NULL CHECK (size_bytes BETWEEN 1 AND 10485760),
    label text NOT NULL DEFAULT '' CHECK (char_length(label) <= 120),
    FOREIGN KEY (owner_id, resource_id) REFERENCES technical_resource (owner_id, id)
);
CREATE INDEX technical_resource_file_scope_idx ON technical_resource_file (owner_id, resource_id, id);
