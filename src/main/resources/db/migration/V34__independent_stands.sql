-- Existing maps continue to use section.tiering until the editor separates a stand.
ALTER TABLE hall ADD COLUMN stands JSON NULL;
ALTER TABLE seat ADD COLUMN stand_key VARCHAR(64) NULL;
