CREATE TABLE section_admission_block (
    section_id BIGINT NOT NULL,
    surface_id BIGINT NOT NULL,
    PRIMARY KEY (section_id, surface_id),
    UNIQUE (surface_id),
    FOREIGN KEY (section_id) REFERENCES section(id) ON DELETE CASCADE,
    FOREIGN KEY (surface_id) REFERENCES layout_surface(id) ON DELETE CASCADE
);
