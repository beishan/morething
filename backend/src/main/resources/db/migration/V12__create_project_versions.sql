CREATE TABLE project_version (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    project_id bigint NOT NULL,
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 80),
    target_date date,
    notes text NOT NULL DEFAULT '',
    status text NOT NULL DEFAULT 'PLANNED' CHECK (status IN ('PLANNED', 'RELEASED')),
    released_at timestamptz,
    FOREIGN KEY (owner_id, project_id) REFERENCES project (owner_id, id),
    UNIQUE (owner_id, project_id, id),
    CHECK ((status = 'RELEASED') = (released_at IS NOT NULL))
);

CREATE UNIQUE INDEX project_version_name_key ON project_version (owner_id, project_id, lower(name));

ALTER TABLE project_requirement ADD COLUMN project_version_id bigint;
ALTER TABLE project_requirement ADD CONSTRAINT project_requirement_version_fk
    FOREIGN KEY (owner_id, project_id, project_version_id)
    REFERENCES project_version (owner_id, project_id, id);

CREATE INDEX project_requirement_version_idx
    ON project_requirement (owner_id, project_id, project_version_id);
