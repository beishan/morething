CREATE TABLE technical_resource (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES sys_user (id),
    title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 160),
    kind text NOT NULL CHECK (kind IN ('NOTE', 'DIMENSIONS', 'PINOUT', 'DATASHEET', 'REFERENCE_MODEL', 'PHOTOS')),
    model text NOT NULL DEFAULT '',
    content text NOT NULL DEFAULT '',
    source_url text NOT NULL DEFAULT '',
    UNIQUE (owner_id, id)
);
CREATE INDEX technical_resource_owner_recent_idx ON technical_resource (owner_id, id DESC);

CREATE TABLE component_resource (
    owner_id bigint NOT NULL,
    component_id bigint NOT NULL,
    resource_id bigint NOT NULL,
    PRIMARY KEY (owner_id, component_id, resource_id),
    FOREIGN KEY (owner_id, component_id) REFERENCES component (owner_id, id),
    FOREIGN KEY (owner_id, resource_id) REFERENCES technical_resource (owner_id, id)
);
