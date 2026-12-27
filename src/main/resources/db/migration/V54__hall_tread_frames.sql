-- Older servers deserialize hall_design strictly. Keep the extra geometry
-- separate and only use it while the design revision still matches.
ALTER TABLE hall_layout ADD COLUMN hall_tread_frames JSON NULL;

-- Preserve any layouts written by builds that stored inline tread frames.
UPDATE hall_layout
SET hall_tread_frames = JSON_OBJECT(
        'revision', COALESCE(CAST(JSON_UNQUOTE(JSON_EXTRACT(hall_design, '$.revision')) AS UNSIGNED), 0),
        'frames', JSON_EXTRACT(hall_design, '$.scene.treadFrames')),
    hall_design = JSON_REMOVE(hall_design, '$.scene.treadFrames')
WHERE JSON_CONTAINS_PATH(hall_design, 'one', '$.scene.treadFrames');
