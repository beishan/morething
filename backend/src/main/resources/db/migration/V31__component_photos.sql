-- A resource can belong to several components and its files can appear in rich notes.
CREATE TABLE component_photo_removal (
    owner_id bigint NOT NULL,
    component_id bigint NOT NULL,
    resource_id bigint NOT NULL,
    file_id bigint NOT NULL REFERENCES technical_resource_file(id) ON DELETE CASCADE,
    PRIMARY KEY (owner_id, component_id, file_id),
    FOREIGN KEY (owner_id, component_id, resource_id)
        REFERENCES component_resource(owner_id, component_id, resource_id) ON DELETE CASCADE
);

CREATE VIEW component_photo AS
SELECT cr.owner_id, cr.component_id, cr.resource_id, f.id, f.name
FROM component_resource cr JOIN technical_resource_file f
    ON f.owner_id = cr.owner_id AND f.resource_id = cr.resource_id
WHERE f.media_type LIKE 'image/%' AND NOT EXISTS (
    SELECT FROM component_photo_removal r
    WHERE r.owner_id = cr.owner_id AND r.component_id = cr.component_id AND r.file_id = f.id
);
