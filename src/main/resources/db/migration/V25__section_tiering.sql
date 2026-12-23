-- Existing sections have no explicit seating elevation and retain their original presentation.
ALTER TABLE section ADD COLUMN tiering JSON NULL;
