CREATE TABLE component (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES sys_user (id),
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 160),
    model text NOT NULL DEFAULT '',
    category text NOT NULL DEFAULT '',
    specification text NOT NULL DEFAULT '',
    storage_location text NOT NULL DEFAULT '',
    quantity integer NOT NULL DEFAULT 0 CHECK (quantity >= 0),
    UNIQUE (owner_id, id)
);
CREATE INDEX component_owner_recent_idx ON component (owner_id, id DESC);

CREATE TABLE stock_movement (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    component_id bigint NOT NULL,
    request_key uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('RECEIPT', 'USE', 'RETURN', 'DISCARD')),
    quantity integer NOT NULL CHECK (quantity > 0),
    balance_after integer NOT NULL CHECK (balance_after >= 0),
    note text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (owner_id, component_id) REFERENCES component (owner_id, id),
    UNIQUE (owner_id, component_id, request_key)
);
CREATE INDEX stock_movement_component_idx ON stock_movement (owner_id, component_id, id DESC);
