-- V31 used each original layout as the venue record. Keep every layout ID,
-- including the IDs pinned by events. Reject ambiguous data before permanent
-- DDL, since MySQL commits each schema change separately.
CREATE TEMPORARY TABLE v38_hall_guard (
    valid_parent INT NOT NULL DEFAULT 1 CHECK (valid_parent = 1),
    valid_default INT NOT NULL DEFAULT 1 CHECK (valid_default = 1),
    unique_names INT NOT NULL DEFAULT 1 CHECK (unique_names = 1),
    valid_media INT NOT NULL DEFAULT 1 CHECK (valid_media = 1),
    valid_layout INT NOT NULL DEFAULT 1 CHECK (valid_layout = 1),
    names_free INT NOT NULL DEFAULT 1 CHECK (names_free = 1)
);

INSERT INTO v38_hall_guard (names_free)
SELECT 0 FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name IN ('hall_layout', 'layout_sequence')
LIMIT 1;

INSERT INTO v38_hall_guard (valid_parent)
SELECT 0 FROM hall h LEFT JOIN hall p ON p.id = h.layout_parent_id
WHERE h.layout_parent_id IS NOT NULL AND (p.id IS NULL OR p.layout_parent_id IS NOT NULL)
LIMIT 1;

INSERT INTO v38_hall_guard (valid_default)
SELECT 0 FROM hall h LEFT JOIN hall d ON d.id = h.default_layout_id
WHERE h.default_layout_id IS NOT NULL
  AND (h.layout_parent_id IS NOT NULL OR d.id IS NULL OR COALESCE(d.layout_parent_id, d.id) <> h.id)
LIMIT 1;

-- V31 uniqueness applied to siblings but excluded the original layout.
INSERT INTO v38_hall_guard (unique_names)
SELECT 0 FROM hall
GROUP BY COALESCE(layout_parent_id, id), layout_name
HAVING COUNT(*) > 1
LIMIT 1;

INSERT INTO v38_hall_guard (valid_media)
SELECT 0 FROM hall_video_file v LEFT JOIN hall h ON h.id = v.hall_id
WHERE h.id IS NULL OR h.layout_parent_id IS NOT NULL
LIMIT 1;

INSERT INTO v38_hall_guard (valid_media)
SELECT 0 FROM hall h JOIN hall p ON p.id = h.layout_parent_id
WHERE (JSON_LENGTH(h.image_urls) > 0 AND NOT (h.image_urls <=> p.image_urls))
   OR (h.video_ref IS NOT NULL AND NOT (h.video_ref <=> p.video_ref))
LIMIT 1;

INSERT INTO v38_hall_guard (valid_layout)
SELECT 0 FROM (
    SELECT hall_id FROM event UNION SELECT hall_id FROM seat
    UNION SELECT hall_id FROM section UNION SELECT hall_id FROM layout_surface
    UNION SELECT hall_id FROM layout_object UNION SELECT hall_id FROM venue_table
) refs LEFT JOIN hall h ON h.id = refs.hall_id
WHERE h.id IS NULL
LIMIT 1;
DROP TEMPORARY TABLE v38_hall_guard;

-- The generator stores the last allocated ID, including any deleted high IDs.
-- Read the live InnoDB counter rather than a cached INFORMATION_SCHEMA value.
SET @v38_stats_expiry = @@SESSION.information_schema_stats_expiry;
SET SESSION information_schema_stats_expiry = 0;
SET @v38_last_id = (
    SELECT GREATEST(0, COALESCE((SELECT MAX(id) FROM hall), 0),
                    CAST(COALESCE(auto_increment, 1) AS DECIMAL(20,0)) - 1)
    FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'hall'
);
SET SESSION information_schema_stats_expiry = @v38_stats_expiry;

CREATE TABLE layout_sequence (
    seq_name VARCHAR(64) NOT NULL PRIMARY KEY,
    last_id BIGINT NOT NULL
) ENGINE=InnoDB;
INSERT INTO layout_sequence (seq_name, last_id) VALUES ('hall_layout', @v38_last_id);

RENAME TABLE hall TO hall_layout;
CREATE TABLE hall (
    id BIGINT NOT NULL PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    name VARCHAR(255) NOT NULL,
    address VARCHAR(255),
    hall_type VARCHAR(20) NOT NULL DEFAULT 'REGULAR',
    image_urls JSON,
    video_ref JSON,
    default_layout_id BIGINT
) ENGINE=InnoDB;

INSERT INTO hall (id, version, created_at, updated_at, name, address, hall_type,
                  image_urls, video_ref, default_layout_id)
SELECT id, version, created_at, updated_at, name, address, hall_type,
       image_urls, video_ref, NULLIF(default_layout_id, id)
FROM hall_layout WHERE layout_parent_id IS NULL;

ALTER TABLE hall_video_file DROP FOREIGN KEY fk_video_hall;
ALTER TABLE hall_video_file ADD CONSTRAINT fk_video_hall
    FOREIGN KEY (hall_id) REFERENCES hall(id) ON DELETE CASCADE;

ALTER TABLE hall_layout
    DROP CHECK chk_default_on_root,
    DROP FOREIGN KEY fk_hall_layout_parent,
    DROP FOREIGN KEY fk_hall_default_layout,
    ADD COLUMN hall_id BIGINT;
UPDATE hall_layout SET hall_id = COALESCE(layout_parent_id, id);

-- Detach only the direct references while retiring AUTO_INCREMENT. In-place
-- renames preserve indexes and both ends of the same-layout composite FKs.
ALTER TABLE event DROP FOREIGN KEY fk_event_hall, RENAME COLUMN hall_id TO layout_id, ALGORITHM=INPLACE;
ALTER TABLE seat DROP FOREIGN KEY fk_seat_hall, RENAME COLUMN hall_id TO layout_id, ALGORITHM=INPLACE;
ALTER TABLE section DROP FOREIGN KEY fk_section_hall, RENAME COLUMN hall_id TO layout_id, ALGORITHM=INPLACE;
ALTER TABLE layout_surface DROP FOREIGN KEY fk_surface_layout, RENAME COLUMN hall_id TO layout_id, ALGORITHM=INPLACE;
ALTER TABLE layout_object DROP FOREIGN KEY fk_layout_object_hall, RENAME COLUMN hall_id TO layout_id, ALGORITHM=INPLACE;
ALTER TABLE venue_table DROP FOREIGN KEY fk_venue_table_hall, RENAME COLUMN hall_id TO layout_id, ALGORITHM=INPLACE;

ALTER TABLE hall_layout
    MODIFY COLUMN id BIGINT NOT NULL,
    MODIFY COLUMN hall_id BIGINT NOT NULL,
    DROP INDEX uq_hall_layout_name,
    DROP COLUMN layout_parent_id,
    DROP COLUMN default_layout_id,
    DROP COLUMN name,
    DROP COLUMN address,
    DROP COLUMN hall_type,
    DROP COLUMN image_urls,
    DROP COLUMN video_ref,
    ADD CONSTRAINT uq_layout_name UNIQUE (hall_id, layout_name),
    ADD CONSTRAINT uq_layout_owner_id UNIQUE (hall_id, id),
    ADD CONSTRAINT fk_layout_hall FOREIGN KEY (hall_id) REFERENCES hall(id);

-- NULL means the original layout. A chosen alternative must belong to this hall.
ALTER TABLE hall ADD CONSTRAINT fk_hall_default_layout
    FOREIGN KEY (id, default_layout_id) REFERENCES hall_layout(hall_id, id);
ALTER TABLE event ADD CONSTRAINT fk_event_layout FOREIGN KEY (layout_id) REFERENCES hall_layout(id);
ALTER TABLE seat ADD CONSTRAINT fk_seat_layout FOREIGN KEY (layout_id) REFERENCES hall_layout(id);
ALTER TABLE section ADD CONSTRAINT fk_section_layout FOREIGN KEY (layout_id) REFERENCES hall_layout(id);
ALTER TABLE layout_surface ADD CONSTRAINT fk_surface_layout FOREIGN KEY (layout_id) REFERENCES hall_layout(id);
ALTER TABLE layout_object ADD CONSTRAINT fk_layout_object_layout FOREIGN KEY (layout_id) REFERENCES hall_layout(id);
ALTER TABLE venue_table ADD CONSTRAINT fk_venue_table_layout FOREIGN KEY (layout_id) REFERENCES hall_layout(id);
