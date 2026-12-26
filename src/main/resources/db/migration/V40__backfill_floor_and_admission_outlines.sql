-- Older layouts use an empty array for the implicit floor. Preserve the
-- configured canvas dimensions independently, using the empty-room defaults
-- only for missing or nonpositive dimensions.
UPDATE hall_layout l
JOIN layout_surface p ON p.layout_id = l.id
SET l.layout_width = IF(l.layout_width > 0, l.layout_width, 1384),
    l.layout_height = IF(l.layout_height > 0, l.layout_height, 850)
WHERE p.surface_key = '@floor'
  AND JSON_TYPE(p.points) = 'ARRAY' AND JSON_LENGTH(p.points) = 0
  AND (COALESCE(l.layout_width, 0) <= 0 OR COALESCE(l.layout_height, 0) <= 0);

UPDATE layout_surface p
JOIN hall_layout l ON l.id = p.layout_id
SET p.points = JSON_ARRAY(
    JSON_OBJECT('x', 0, 'y', 0),
    JSON_OBJECT('x', l.layout_width, 'y', 0),
    JSON_OBJECT('x', l.layout_width, 'y', l.layout_height),
    JSON_OBJECT('x', 0, 'y', l.layout_height)
)
WHERE p.surface_key = '@floor'
  AND JSON_TYPE(p.points) = 'ARRAY' AND JSON_LENGTH(p.points) = 0;

-- Only a non-seated layout's sole GA section can inherit the whole floor.
-- Keep explicit outlines, split zones and incomplete legacy links intact.
UPDATE section s
JOIN hall_layout l ON l.id = s.layout_id
JOIN layout_surface p ON p.layout_id = l.id AND p.id = s.surface_id
LEFT JOIN section sibling ON sibling.layout_id = l.id AND sibling.id <> s.id
SET s.points = p.points
WHERE l.is_seated = 0 AND sibling.id IS NULL
  AND s.booking_mode = 'GENERAL_ADMISSION' AND p.surface_key = '@floor'
  AND JSON_TYPE(s.points) = 'ARRAY' AND JSON_LENGTH(s.points) = 0
  AND JSON_TYPE(p.points) = 'ARRAY' AND JSON_LENGTH(p.points) >= 3;
