CREATE TABLE component_revision (
    owner_id bigint NOT NULL,
    component_id bigint NOT NULL,
    resource_id bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    previous_sheet jsonb,
    current_sheet jsonb NOT NULL,
    PRIMARY KEY (owner_id, component_id, resource_id),
    FOREIGN KEY (owner_id, component_id) REFERENCES component (owner_id, id),
    FOREIGN KEY (owner_id, resource_id) REFERENCES technical_resource (owner_id, id)
);
CREATE INDEX component_model_lookup ON component (owner_id, upper(regexp_replace(model, '[[:space:]]', '', 'g')), id DESC);
