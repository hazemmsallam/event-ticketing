-- A V31 hall row is already the stable layout referenced by events and seats.
-- Retain hall.stands as the untouched V34 snapshot; runtime reads layout_surface only.
ALTER TABLE hall ADD COLUMN hall_type VARCHAR(20) NOT NULL DEFAULT 'REGULAR';

CREATE TABLE layout_surface (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    hall_id BIGINT NOT NULL,
    surface_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(255) NOT NULL,
    surface_type VARCHAR(24) NOT NULL,
    steps INT,
    points JSON NOT NULL,
    tiering JSON,
    CONSTRAINT fk_surface_layout FOREIGN KEY (hall_id) REFERENCES hall(id),
    CONSTRAINT uq_surface_layout_key UNIQUE (hall_id, surface_key),
    CONSTRAINT uq_surface_layout_id UNIQUE (hall_id, id)
) ENGINE=InnoDB;

INSERT INTO layout_surface(created_at,updated_at,hall_id,surface_key,name,surface_type,steps,points)
SELECT NOW(6), NOW(6), id, '@floor', 'Floor', 'FLAT', 0, JSON_ARRAY() FROM hall;

INSERT INTO layout_surface(created_at,updated_at,hall_id,surface_key,name,surface_type,points,tiering)
SELECT NOW(6), NOW(6), h.id, j.surface_key, j.surface_name, 'TIERED',
       JSON_EXTRACT(h.stands, CONCAT('$[',j.seq-1,'].points')),
       JSON_EXTRACT(h.stands, CONCAT('$[',j.seq-1,'].tiering'))
FROM hall h JOIN JSON_TABLE(COALESCE(h.stands, JSON_ARRAY()), '$[*]' COLUMNS(
    seq FOR ORDINALITY, surface_key VARCHAR(64) PATH '$.key', surface_name VARCHAR(255) PATH '$.name'
)) AS j ON TRUE;

ALTER TABLE section ADD COLUMN surface_id BIGINT,
    ADD CONSTRAINT fk_section_layout_surface FOREIGN KEY (hall_id,surface_id)
        REFERENCES layout_surface(hall_id,id);

-- No renumbering, cloning, splitting fares or changing booking references. A shared
-- V34 zone is represented by its original seat-level keys, not by an arbitrary stand.
UPDATE section s
LEFT JOIN (
    SELECT section_id, COUNT(DISTINCT CAST(stand_key AS BINARY)) AS n, MIN(stand_key) AS only_key
    FROM seat WHERE stand_key IS NOT NULL GROUP BY section_id
) m ON m.section_id=s.id
JOIN layout_surface p ON p.hall_id=s.hall_id AND CAST(p.surface_key AS BINARY)=CAST(COALESCE(m.only_key,'@floor') AS BINARY)
SET s.surface_id=p.id WHERE m.n IS NULL OR m.n=1;
