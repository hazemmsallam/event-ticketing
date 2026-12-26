-- Validate the V36 links before any permanent DDL. MySQL commits table changes
-- separately. Never infer chair membership from a label or from proximity.
CREATE TEMPORARY TABLE v37_table_guard (
    valid_link INT NOT NULL CHECK (valid_link = 1)
);

-- Every table needs its own layout's floor. Decorations cannot carry sales data.
INSERT INTO v37_table_guard
SELECT 0
FROM layout_object o
LEFT JOIN layout_surface p ON p.hall_id = o.hall_id AND p.surface_key = '@floor'
LEFT JOIN section s ON s.hall_id = o.hall_id AND s.id = o.section_id
WHERE (o.object_type = 'TABLE' AND (
          p.id IS NULL OR (o.section_id IS NOT NULL AND s.id IS NULL)
          OR (o.table_key IS NOT NULL AND (s.id IS NULL OR s.booking_mode <> 'SEATED'))))
   OR (o.object_type <> 'TABLE' AND (o.section_id IS NOT NULL OR o.table_key IS NOT NULL))
LIMIT 1;

-- Match the case-sensitive key within the same layout and sales section.
INSERT INTO v37_table_guard
SELECT 0
FROM seat s
LEFT JOIN layout_object o ON o.hall_id = s.hall_id AND o.table_key = s.table_key
    AND o.object_type = 'TABLE' AND o.section_id = s.section_id
WHERE s.table_key IS NOT NULL AND o.id IS NULL
LIMIT 1;

-- Overrides and imported passes must target a configured table in the event layout.
INSERT INTO v37_table_guard
SELECT 0
FROM (
    SELECT event_id, table_id FROM event_table_override
    UNION ALL
    SELECT event_id, table_id FROM seat_ticket_stock WHERE table_id IS NOT NULL
) t
JOIN event e ON e.id = t.event_id
LEFT JOIN layout_object o ON o.id = t.table_id AND o.hall_id = e.hall_id
    AND o.object_type = 'TABLE' AND o.table_key IS NOT NULL
WHERE o.id IS NULL
LIMIT 1;
DROP TEMPORARY TABLE v37_table_guard;

ALTER TABLE section ADD CONSTRAINT uq_section_layout_id UNIQUE (hall_id, id);

-- Old IDs remain unchanged for bookings and tickets. Start newly allocated IDs
-- above the legacy object range for clients that still render one combined list.
CREATE TABLE venue_table (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    hall_id BIGINT NOT NULL,
    surface_id BIGINT NOT NULL,
    section_id BIGINT,
    table_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin,
    label VARCHAR(80),
    shape VARCHAR(16),
    layout_x INT,
    layout_y INT,
    layout_z INT,
    rotation_degrees INT,
    layout_width INT,
    layout_depth INT,
    object_height INT,
    guest_capacity INT,
    selling_mode VARCHAR(24),
    ticket_mode VARCHAR(24),
    CONSTRAINT uq_venue_table_layout_id UNIQUE (hall_id, id),
    CONSTRAINT uq_venue_table_key UNIQUE (hall_id, table_key),
    CONSTRAINT fk_venue_table_hall FOREIGN KEY (hall_id) REFERENCES hall(id),
    CONSTRAINT fk_venue_table_surface FOREIGN KEY (hall_id, surface_id) REFERENCES layout_surface(hall_id, id),
    CONSTRAINT fk_venue_table_section FOREIGN KEY (hall_id, section_id) REFERENCES section(hall_id, id),
    CONSTRAINT chk_venue_table_config CHECK (
        (table_key IS NULL AND guest_capacity IS NULL AND selling_mode IS NULL AND ticket_mode IS NULL)
        OR (table_key IS NOT NULL AND guest_capacity IS NOT NULL AND guest_capacity BETWEEN 1 AND 500
            AND selling_mode IS NOT NULL AND ticket_mode IS NOT NULL
            AND ((selling_mode = 'INDIVIDUAL_SEATS' AND ticket_mode = 'PER_SEAT')
                OR (selling_mode = 'WHOLE_TABLE' AND ticket_mode IN ('PER_TABLE', 'PER_SEAT'))))
    )
) ENGINE=InnoDB AUTO_INCREMENT=1000000000;

-- Preserve unconfigured drawings with null keys, including their complete 3D footprint.
INSERT INTO venue_table (id, version, created_at, updated_at, hall_id, surface_id, section_id, table_key,
                         label, shape, layout_x, layout_y, layout_z, rotation_degrees, layout_width,
                         layout_depth, object_height, guest_capacity, selling_mode, ticket_mode)
SELECT o.id, o.version, o.created_at, o.updated_at, o.hall_id, p.id, o.section_id, o.table_key,
       o.label, o.shape, o.layout_x, o.layout_y, o.layout_z, o.rotation_degrees, o.layout_width,
       o.layout_depth, o.object_height, o.guest_capacity, o.selling_mode, o.ticket_mode
FROM layout_object o
JOIN layout_surface p ON p.hall_id = o.hall_id AND p.surface_key = '@floor'
WHERE o.object_type = 'TABLE';

ALTER TABLE seat
    ADD COLUMN table_id BIGINT,
    ADD CONSTRAINT fk_seat_venue_table FOREIGN KEY (hall_id, table_id) REFERENCES venue_table(hall_id, id);

UPDATE seat s JOIN venue_table t ON t.hall_id = s.hall_id AND t.table_key = s.table_key
SET s.table_id = t.id;

-- Install replacements before releasing the old constraints. The historical
-- booking_table, booking_seat and ticket records already carry the same IDs.
ALTER TABLE event_table_override
    ADD CONSTRAINT fk_override_venue_table FOREIGN KEY (table_id) REFERENCES venue_table(id);
ALTER TABLE seat_ticket_stock
    ADD CONSTRAINT fk_stock_venue_table FOREIGN KEY (table_id) REFERENCES venue_table(id);
ALTER TABLE event_table_override DROP FOREIGN KEY fk_table_override_object;
ALTER TABLE seat_ticket_stock DROP FOREIGN KEY fk_stock_table;

ALTER TABLE seat DROP INDEX idx_seat_table_key, DROP COLUMN table_key;
DELETE FROM layout_object WHERE object_type = 'TABLE';
ALTER TABLE layout_object DROP CHECK chk_layout_table_config, DROP FOREIGN KEY fk_layout_table_section;
ALTER TABLE layout_object
    DROP INDEX uq_layout_table_key,
    DROP COLUMN table_key,
    DROP COLUMN section_id,
    DROP COLUMN guest_capacity,
    DROP COLUMN selling_mode,
    DROP COLUMN ticket_mode,
    ADD CONSTRAINT chk_layout_decoration CHECK (object_type <> 'TABLE');
