ALTER TABLE project
    ADD COLUMN pause_reason text NOT NULL DEFAULT '' CHECK (char_length(pause_reason) <= 1000),
    ADD COLUMN resume_note text NOT NULL DEFAULT '' CHECK (char_length(resume_note) <= 1000);
