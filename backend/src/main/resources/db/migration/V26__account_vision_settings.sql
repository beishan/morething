CREATE TABLE account_vision_settings (
    owner_id bigint PRIMARY KEY REFERENCES sys_user(id) ON DELETE CASCADE,
    destination text NOT NULL,
    model text NOT NULL,
    page_limit integer NOT NULL CHECK (page_limit BETWEEN 1 AND 10),
    enabled boolean NOT NULL,
    revision uuid NOT NULL UNIQUE
);
