-- An unset layout preserves its original styling. Events inherit their pinned layout unless overridden.
ALTER TABLE hall ADD COLUMN appearance JSON NULL;
ALTER TABLE event ADD COLUMN appearance JSON NULL;
