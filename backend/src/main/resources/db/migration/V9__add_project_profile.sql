ALTER TABLE project
    ADD COLUMN goal text NOT NULL DEFAULT '',
    ADD COLUMN planned_start date,
    ADD COLUMN planned_end date,
    ADD CONSTRAINT project_planned_date_order
        CHECK (planned_start IS NULL OR planned_end IS NULL OR planned_start <= planned_end);
