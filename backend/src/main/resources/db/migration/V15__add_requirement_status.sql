ALTER TABLE project_requirement
    ADD COLUMN status text NOT NULL DEFAULT 'DRAFT',
    ADD CONSTRAINT project_requirement_status_check
        CHECK (status IN ('DRAFT', 'PLANNED', 'ACTIVE', 'REVIEW', 'DONE', 'SHELVED', 'CANCELLED')),
    ADD CONSTRAINT project_requirement_acceptance_check
        CHECK (status <> 'DONE' OR NOT (criteria @> '[{"passed":false}]'::jsonb));
