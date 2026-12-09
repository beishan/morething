CREATE TABLE component_purchase (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    component_id bigint NOT NULL,
    purchased_on date NOT NULL,
    vendor text NOT NULL DEFAULT '',
    purchase_url text NOT NULL DEFAULT '',
    ordered_quantity integer NOT NULL CHECK (ordered_quantity > 0),
    received_quantity integer NOT NULL DEFAULT 0
        CHECK (received_quantity BETWEEN 0 AND ordered_quantity),
    FOREIGN KEY (owner_id, component_id) REFERENCES component (owner_id, id),
    UNIQUE (owner_id, component_id, id)
);

CREATE INDEX component_purchase_recent_idx ON component_purchase (owner_id, component_id, id DESC);
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_scope_key UNIQUE (owner_id, component_id, id);

CREATE TABLE component_purchase_receipt (
    owner_id bigint NOT NULL,
    component_id bigint NOT NULL,
    purchase_id bigint NOT NULL,
    request_key uuid NOT NULL,
    movement_id bigint NOT NULL UNIQUE,
    PRIMARY KEY (owner_id, component_id, purchase_id, request_key),
    FOREIGN KEY (owner_id, component_id, purchase_id)
        REFERENCES component_purchase (owner_id, component_id, id),
    FOREIGN KEY (owner_id, component_id, movement_id)
        REFERENCES stock_movement (owner_id, component_id, id)
);
