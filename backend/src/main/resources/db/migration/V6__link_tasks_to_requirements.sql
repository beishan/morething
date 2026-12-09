ALTER TABLE project_requirement ADD CONSTRAINT project_requirement_scope_key
    UNIQUE (owner_id, project_id, id);

ALTER TABLE project_task
    ADD COLUMN requirement_id bigint,
    ADD CONSTRAINT project_task_requirement_fk
        FOREIGN KEY (owner_id, project_id, requirement_id)
        REFERENCES project_requirement (owner_id, project_id, id);

CREATE INDEX project_task_requirement_idx
    ON project_task (owner_id, project_id, requirement_id);
