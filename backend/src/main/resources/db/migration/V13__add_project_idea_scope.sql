ALTER TABLE idea ADD COLUMN project_id bigint;

ALTER TABLE idea ADD CONSTRAINT idea_project_scope_fk
    FOREIGN KEY (owner_id, project_id) REFERENCES project (owner_id, id);

CREATE INDEX idea_project_inbox_idx
    ON idea (owner_id, project_id, status, created_at DESC, id DESC);
