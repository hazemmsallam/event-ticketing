-- V35 copied explicit stands into layout_surface. Resolve the V34 wire key within
-- its own layout before dropping anything. A dangling key must fail the migration,
-- never silently turn an elevated seat into a floor seat.
CREATE TEMPORARY TABLE seat_surface_links (
    seat_id BIGINT PRIMARY KEY,
    surface_id BIGINT NOT NULL
);
INSERT INTO seat_surface_links (seat_id, surface_id)
SELECT s.id, p.id
FROM seat s
LEFT JOIN layout_surface p ON p.hall_id = s.hall_id
    AND CAST(p.surface_key AS BINARY) = CAST(s.stand_key AS BINARY)
WHERE s.stand_key IS NOT NULL;

-- A sales section may span multiple surfaces. Its seats keep their individual
-- physical membership. NULL denotes the implicit floor, as in the editor API.
ALTER TABLE seat
    ADD COLUMN surface_id BIGINT,
    ADD CONSTRAINT fk_seat_layout_surface FOREIGN KEY (hall_id, surface_id)
        REFERENCES layout_surface (hall_id, id);

UPDATE seat s JOIN seat_surface_links links ON links.seat_id = s.id
SET s.surface_id = links.surface_id;
DROP TEMPORARY TABLE seat_surface_links;

-- Only unassigned drafts have a free-form name. Booking and ticket snapshots
-- deliberately keep the historical name that was sold.
UPDATE seat SET section_name = NULL WHERE section_id IS NOT NULL AND section_name IS NOT NULL;
ALTER TABLE seat
    DROP COLUMN stand_key,
    RENAME COLUMN section_name TO draft_section_name,
    ADD CONSTRAINT chk_seat_draft_section_name CHECK (section_id IS NULL OR draft_section_name IS NULL);

-- The event references one pinned layout. Its current capacity lives there.
ALTER TABLE event DROP COLUMN max_capacity;
ALTER TABLE hall DROP COLUMN num_rows, DROP COLUMN num_columns, DROP COLUMN stands;
