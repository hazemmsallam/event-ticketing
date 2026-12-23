-- Existing halls have no gallery. Array order is the display order.
ALTER TABLE hall ADD COLUMN image_urls JSON NULL;
