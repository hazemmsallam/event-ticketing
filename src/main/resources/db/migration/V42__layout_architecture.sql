CREATE TABLE architecture_template (
    code VARCHAR(32) NOT NULL PRIMARY KEY,
    display_name VARCHAR(80) NOT NULL
);
INSERT INTO architecture_template (code, display_name) VALUES
    ('STANDARD','Standard hall'), ('LUXURY_BALLROOM','Luxury Ballroom'),
    ('CULTURE_PALACE','Culture Palace'), ('ROMAN_THEATRE','Roman Theatre'),
    ('CUSTOM','Custom');

ALTER TABLE hall_layout ADD COLUMN architecture_template VARCHAR(32) NULL;
UPDATE hall_layout l SET architecture_template = CASE
    WHEN venue_style LIKE 'ROMAN-%' THEN 'ROMAN_THEATRE'
    WHEN venue_style LIKE 'AUDITORIUM-%' THEN 'CULTURE_PALACE'
    WHEN EXISTS (SELECT 1 FROM venue_table t WHERE t.layout_id=l.id)
        AND NOT EXISTS (SELECT 1 FROM layout_surface s WHERE s.layout_id=l.id AND s.surface_type <> 'FLAT')
        AND NOT EXISTS (SELECT 1 FROM section z WHERE z.layout_id=l.id AND z.booking_mode='GENERAL_ADMISSION')
        THEN 'LUXURY_BALLROOM'
    ELSE 'STANDARD' END;
UPDATE hall_layout SET venue_style=CONCAT('GOLD-',SUBSTRING_INDEX(venue_style,'-',-1))
    WHERE venue_style LIKE 'ROMAN-%' OR venue_style LIKE 'AUDITORIUM-%';
ALTER TABLE hall_layout MODIFY architecture_template VARCHAR(32) NOT NULL DEFAULT 'STANDARD',
    ADD CONSTRAINT fk_layout_architecture FOREIGN KEY (architecture_template) REFERENCES architecture_template(code);
