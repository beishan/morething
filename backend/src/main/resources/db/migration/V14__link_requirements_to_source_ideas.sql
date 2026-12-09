ALTER TABLE project_requirement
    ADD COLUMN source_idea_id bigint,
    ADD CONSTRAINT requirement_source_idea_fk
        FOREIGN KEY (owner_id, source_idea_id) REFERENCES idea (owner_id, id),
    ADD CONSTRAINT requirement_source_idea_key
        UNIQUE (owner_id, project_id, source_idea_id);
