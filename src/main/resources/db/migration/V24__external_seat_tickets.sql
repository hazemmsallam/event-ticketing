-- Existing events keep the generated-ticket flow. Inventory is separate from paid tickets.
ALTER TABLE event ADD COLUMN external_seat_tickets TINYINT(1) NOT NULL DEFAULT 0;
ALTER TABLE ticket ADD COLUMN barcode VARCHAR(48) NULL;

CREATE TABLE seat_ticket_stock (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    event_id      BIGINT       NOT NULL,
    seat_id       BIGINT       NOT NULL,
    ticket_number VARCHAR(48)  NOT NULL,
    barcode       VARCHAR(48)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_stock_event_seat UNIQUE (event_id, seat_id),
    CONSTRAINT uq_stock_ticket UNIQUE (ticket_number),
    CONSTRAINT uq_stock_barcode UNIQUE (barcode),
    CONSTRAINT fk_stock_event FOREIGN KEY (event_id) REFERENCES event (id),
    CONSTRAINT fk_stock_seat FOREIGN KEY (seat_id) REFERENCES seat (id)
) ENGINE = InnoDB;
