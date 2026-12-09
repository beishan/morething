ALTER TABLE project ADD CONSTRAINT project_owner_id_id_key UNIQUE (owner_id, id);

CREATE TABLE project_task (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    project_id bigint NOT NULL,
    title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 160),
    due_date date,
    status text NOT NULL DEFAULT 'TODO'
        CHECK (status IN ('TODO', 'ACTIVE', 'BLOCKED', 'DONE', 'CANCELLED')),
    completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (owner_id, project_id) REFERENCES project (owner_id, id),
    CHECK ((status = 'DONE') = (completed_at IS NOT NULL))
);

CREATE INDEX project_task_owner_project_idx ON project_task (owner_id, project_id, id);
