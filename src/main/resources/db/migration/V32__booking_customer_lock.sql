-- A customer's first two holds can target different events before any booking
-- exists to lock. This stable key serializes the check and insert across nodes.
CREATE TABLE booking_customer_lock (
    customer_ref CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY
) ENGINE=InnoDB;
