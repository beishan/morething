CREATE TABLE idea (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES sys_user (id),
    content text NOT NULL CHECK (char_length(content) BETWEEN 1 AND 10000),
    status text NOT NULL DEFAULT 'INBOX' CHECK (status IN ('INBOX', 'SHELVED', 'DISCARDED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idea_owner_status_recent_idx ON idea (owner_id, status, created_at DESC, id DESC);
