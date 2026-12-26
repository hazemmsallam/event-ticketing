CREATE TABLE architecture_template_hall_type (
    template_code VARCHAR(32) NOT NULL,
    hall_type VARCHAR(20) NOT NULL,
    PRIMARY KEY (template_code, hall_type),
    CONSTRAINT fk_template_type_code FOREIGN KEY (template_code) REFERENCES architecture_template(code),
    CONSTRAINT chk_template_type CHECK (hall_type IN ('REGULAR','AMPHITHEATER'))
);

INSERT INTO architecture_template_hall_type (template_code,hall_type) VALUES
    ('STANDARD','REGULAR'),
    ('LUXURY_BALLROOM','REGULAR'),
    ('CULTURE_PALACE','REGULAR'),
    ('ROMAN_THEATRE','AMPHITHEATER'),
    ('CUSTOM','REGULAR'),
    ('CUSTOM','AMPHITHEATER');

-- Preserve explicit assignments. Only replace the old implicit STANDARD default on amphitheatres.
UPDATE hall_layout l JOIN hall h ON h.id=l.hall_id
SET l.architecture_template='CUSTOM'
WHERE h.hall_type='AMPHITHEATER' AND l.architecture_template='STANDARD';
