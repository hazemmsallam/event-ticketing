CREATE TABLE event_seat_block (
    event_id BIGINT NOT NULL,
    seat_id BIGINT NOT NULL,
    PRIMARY KEY (event_id,seat_id),
    FOREIGN KEY(event_id) REFERENCES event(id) ON DELETE CASCADE,
    FOREIGN KEY(seat_id) REFERENCES seat(id) ON DELETE CASCADE
);
