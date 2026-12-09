CREATE TABLE project_requirement (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    project_id bigint NOT NULL,
    title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 160),
    description text NOT NULL DEFAULT '',
    priority text NOT NULL CHECK (priority IN ('REQUIRED', 'IMPORTANT', 'OPTIONAL')),
    criteria jsonb NOT NULL CHECK (jsonb_typeof(criteria) = 'array'),
    version integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (owner_id, project_id) REFERENCES project (owner_id, id)
);

CREATE INDEX project_requirement_owner_project_idx
    ON project_requirement (owner_id, project_id, id);
