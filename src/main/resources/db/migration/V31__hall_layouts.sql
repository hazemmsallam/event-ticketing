-- Existing hall rows remain the first layout. The current event.hall_id, seat IDs,
-- ticket stock, pricing and booking FKs therefore still identify the exact same plan.
-- A child owns only its own geometry. A NULL default on a root selects the root itself.
ALTER TABLE hall
    ADD COLUMN layout_parent_id BIGINT NULL,
    ADD COLUMN layout_name VARCHAR(100) NOT NULL DEFAULT 'Original layout',
    ADD COLUMN default_layout_id BIGINT NULL,
    ADD CONSTRAINT uq_hall_layout_name UNIQUE (layout_parent_id, layout_name),
    ADD CONSTRAINT fk_hall_layout_parent FOREIGN KEY (layout_parent_id) REFERENCES hall(id),
    ADD CONSTRAINT fk_hall_default_layout FOREIGN KEY (default_layout_id) REFERENCES hall(id),
    ADD CONSTRAINT chk_default_on_root CHECK (layout_parent_id IS NULL OR default_layout_id IS NULL);
