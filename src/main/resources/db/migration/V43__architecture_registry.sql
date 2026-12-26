ALTER TABLE architecture_template
    ADD COLUMN renderer_key VARCHAR(48) NOT NULL DEFAULT 'standard',
    ADD COLUMN renderer_version INT NOT NULL DEFAULT 1,
    ADD COLUMN thumbnail VARCHAR(64) NULL,
    ADD COLUMN enabled BOOLEAN NOT NULL DEFAULT TRUE,
    ADD CONSTRAINT chk_renderer_version CHECK (renderer_version >= 1),
    ADD CONSTRAINT chk_default_architecture CHECK (code <> 'STANDARD' OR enabled = TRUE);

UPDATE architecture_template SET renderer_key = CASE code
    WHEN 'CULTURE_PALACE' THEN 'auditorium'
    WHEN 'ROMAN_THEATRE' THEN 'roman'
    WHEN 'LUXURY_BALLROOM' THEN 'ballroom'
    WHEN 'CUSTOM' THEN 'custom'
    ELSE 'standard' END;
UPDATE architecture_template SET thumbnail = renderer_key;
