ALTER TABLE project ADD COLUMN archived_at timestamptz;

CREATE INDEX project_archive_lookup_idx
    ON project (owner_id, (archived_at IS NOT NULL), id DESC);
