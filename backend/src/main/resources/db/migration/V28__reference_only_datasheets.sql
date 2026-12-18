-- Existing imports may provide the baseline for pre-versioned components.
ALTER TABLE technical_resource ADD COLUMN reference_only boolean NOT NULL DEFAULT false;
