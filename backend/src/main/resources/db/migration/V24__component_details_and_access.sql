ALTER TABLE component
    ADD COLUMN manufacturer text NOT NULL DEFAULT '',
    ADD COLUMN package_type text NOT NULL DEFAULT '',
    ADD COLUMN parameters jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(parameters) = 'array');

CREATE TABLE component_access (
    owner_id bigint PRIMARY KEY REFERENCES sys_user(id) ON DELETE CASCADE,
    token_hash bytea NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL
);
