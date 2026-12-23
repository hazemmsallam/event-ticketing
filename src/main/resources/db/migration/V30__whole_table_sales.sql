-- Existing events inherit hall defaults. An unconfigured drawing is never sellable.
CREATE TABLE event_table_override (
    event_id BIGINT NOT NULL,
    table_id BIGINT NOT NULL,
    selling_mode VARCHAR(24) NOT NULL,
    ticket_mode VARCHAR(16) NOT NULL,
    price DECIMAL(12,2),
    PRIMARY KEY (event_id, table_id),
    CONSTRAINT fk_table_override_event FOREIGN KEY (event_id) REFERENCES event (id),
    CONSTRAINT fk_table_override_object FOREIGN KEY (table_id) REFERENCES layout_object (id)
) ENGINE=InnoDB;

-- Historical order snapshot, also the exclusive lock for a table with no mapped seats.
CREATE TABLE booking_table (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    booking_id BIGINT NOT NULL,
    event_id BIGINT NOT NULL,
    table_id BIGINT NOT NULL,
    table_label VARCHAR(80) NOT NULL,
    section_id BIGINT NOT NULL,
    section_name VARCHAR(120) NOT NULL,
    guest_capacity INT NOT NULL,
    ticket_mode VARCHAR(16) NOT NULL,
    price DECIMAL(12,2) NOT NULL,
    service_fee DECIMAL(12,2) NOT NULL,
    status VARCHAR(16) NOT NULL,
    active_table_id BIGINT GENERATED ALWAYS AS (
        CASE WHEN status IN ('HELD','BOOKED') THEN table_id ELSE NULL END
    ) STORED,
    UNIQUE KEY uq_booking_table_active (event_id, active_table_id),
    CONSTRAINT fk_booking_table_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
    CONSTRAINT fk_booking_table_event FOREIGN KEY (event_id) REFERENCES event (id)
) ENGINE=InnoDB;

ALTER TABLE booking_seat ADD COLUMN table_id BIGINT NULL;
ALTER TABLE ticket ADD COLUMN table_id BIGINT NULL,
    ADD COLUMN table_label VARCHAR(80) NULL,
    ADD COLUMN guest_count INT NOT NULL DEFAULT 1;

-- Keep a single ticket/barcode namespace for both imported seats and whole-table passes.
ALTER TABLE seat_ticket_stock MODIFY COLUMN seat_id BIGINT NULL,
    ADD COLUMN table_id BIGINT NULL,
    ADD CONSTRAINT fk_stock_table FOREIGN KEY (table_id) REFERENCES layout_object (id),
    ADD CONSTRAINT uq_stock_event_table UNIQUE (event_id, table_id),
    ADD CONSTRAINT ck_stock_target CHECK ((seat_id IS NULL) <> (table_id IS NULL));
