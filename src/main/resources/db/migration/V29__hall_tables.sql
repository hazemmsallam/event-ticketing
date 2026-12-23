-- Unconfigured legacy drawings and individual seats keep null membership.
ALTER TABLE layout_object
    ADD COLUMN table_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN section_id BIGINT NULL,
    ADD COLUMN guest_capacity INT NULL,
    ADD COLUMN selling_mode VARCHAR(24) NULL,
    ADD COLUMN ticket_mode VARCHAR(24) NULL,
    ADD CONSTRAINT uq_layout_table_key UNIQUE (hall_id, table_key),
    ADD CONSTRAINT fk_layout_table_section FOREIGN KEY (section_id) REFERENCES section (id) ON DELETE SET NULL,
    ADD CONSTRAINT chk_layout_table_config CHECK (
        (table_key IS NULL AND guest_capacity IS NULL AND selling_mode IS NULL AND ticket_mode IS NULL)
        OR (object_type = 'TABLE' AND table_key IS NOT NULL
            AND guest_capacity IS NOT NULL AND guest_capacity BETWEEN 1 AND 500
            AND selling_mode IS NOT NULL AND ticket_mode IS NOT NULL
            AND ((selling_mode = 'INDIVIDUAL_SEATS' AND ticket_mode = 'PER_SEAT')
                OR (selling_mode = 'WHOLE_TABLE' AND ticket_mode IN ('PER_TABLE', 'PER_SEAT'))))
    );

ALTER TABLE seat
    ADD COLUMN table_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD INDEX idx_seat_table_key (hall_id, table_key);
