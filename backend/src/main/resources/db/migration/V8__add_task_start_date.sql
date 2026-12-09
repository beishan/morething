ALTER TABLE project_task ADD COLUMN start_date date;
ALTER TABLE project_task ADD CONSTRAINT project_task_date_order
    CHECK (start_date IS NULL OR due_date IS NULL OR start_date <= due_date);
