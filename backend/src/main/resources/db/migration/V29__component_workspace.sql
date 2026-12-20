CREATE TABLE component_workspace (
    owner_id bigint PRIMARY KEY REFERENCES sys_user(id),
    card_view boolean NOT NULL DEFAULT true,
    categories jsonb,
    revision integer NOT NULL DEFAULT 0
);

ALTER TABLE component
    ADD COLUMN unit text NOT NULL DEFAULT '个',
    ADD COLUMN purchase_info jsonb,
    ADD COLUMN locations jsonb,
    ADD COLUMN creation_key uuid,
    ADD COLUMN cover_id bigint REFERENCES technical_resource_file(id),
    ADD UNIQUE (owner_id, creation_key);

ALTER TABLE stock_movement
    ADD COLUMN location text,
    ADD COLUMN local_quantity integer,
    ADD COLUMN location_before integer,
    ADD COLUMN location_after integer;

CREATE INDEX component_category_idx ON component(owner_id, category, id DESC);
