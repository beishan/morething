CREATE TABLE product (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES sys_user (id),
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 160),
    brand text NOT NULL DEFAULT '',
    model text NOT NULL DEFAULT '',
    category text NOT NULL DEFAULT '',
    UNIQUE (owner_id, id)
);
CREATE INDEX product_owner_category_idx ON product (owner_id, category, id DESC);

CREATE TABLE manual (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id bigint NOT NULL,
    product_id bigint NOT NULL,
    title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 160),
    content text NOT NULL CHECK (char_length(content) BETWEEN 1 AND 50000),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (owner_id, product_id) REFERENCES product (owner_id, id)
);
CREATE INDEX manual_product_idx ON manual (owner_id, product_id, id);
