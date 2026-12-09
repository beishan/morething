CREATE TABLE project_log (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    project_id bigint NOT NULL,
    occurred_on date NOT NULL,
    kind text NOT NULL CHECK (kind IN ('NOTE', 'PROGRESS', 'ISSUE', 'DECISION', 'TEST', 'SUMMARY')),
    content text NOT NULL CHECK (char_length(content) BETWEEN 1 AND 10000),
    next_step text NOT NULL DEFAULT '' CHECK (char_length(next_step) <= 1000),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (owner_id, project_id) REFERENCES project (owner_id, id)
);

CREATE INDEX project_log_timeline_idx
    ON project_log (owner_id, project_id, occurred_on DESC, id DESC);
