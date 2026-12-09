ALTER TABLE manual_file ADD COLUMN sort_position integer CHECK (sort_position > 0);
