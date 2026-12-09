ALTER TABLE idea ADD CONSTRAINT idea_owner_id_id_key UNIQUE (owner_id, id);
ALTER TABLE idea DROP CONSTRAINT idea_status_check;
ALTER TABLE idea ADD CONSTRAINT idea_status_check
    CHECK (status IN ('INBOX', 'SHELVED', 'DISCARDED', 'ADOPTED'));

CREATE TABLE project (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES sys_user (id),
    source_idea_id bigint,
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 120),
    background text NOT NULL DEFAULT '',
    status text NOT NULL DEFAULT 'PLANNED'
        CHECK (status IN ('PLANNED', 'ACTIVE', 'PAUSED', 'COMPLETED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (owner_id, source_idea_id),
    FOREIGN KEY (owner_id, source_idea_id) REFERENCES idea (owner_id, id)
);

CREATE INDEX project_owner_recent_idx ON project (owner_id, id DESC);
