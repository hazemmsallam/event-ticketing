-- Existing layouts infer adjacency from their geometry. Only manual overrides
-- need storage. Physical positions do not change the numbers on tickets.
ALTER TABLE seat
    ADD COLUMN assignment_block INT NULL,
    ADD COLUMN assignment_position INT NULL,
    ADD CONSTRAINT chk_seat_assignment_order CHECK (
        (assignment_block IS NULL AND assignment_position IS NULL)
        OR (assignment_block IS NOT NULL AND assignment_position IS NOT NULL
            AND assignment_block BETWEEN 1 AND 5000 AND assignment_position BETWEEN 1 AND 5000)
    );
