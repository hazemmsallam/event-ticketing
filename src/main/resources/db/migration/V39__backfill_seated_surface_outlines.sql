-- A single seated section can use its stand's full outline. Older editors
-- stored only the stand polygon and left the section boundary empty.
UPDATE section s
JOIN layout_surface p ON p.layout_id = s.layout_id AND p.id = s.surface_id
LEFT JOIN section sibling ON sibling.layout_id = p.layout_id
                         AND sibling.surface_id = p.id AND sibling.id <> s.id
SET s.points = p.points
WHERE s.booking_mode = 'SEATED'
  AND p.surface_key <> '@floor'
  AND JSON_TYPE(s.points) = 'ARRAY' AND JSON_LENGTH(s.points) = 0
  AND JSON_TYPE(p.points) = 'ARRAY' AND JSON_LENGTH(p.points) >= 3
  AND sibling.id IS NULL
  -- A section spanning stands may be linked only through its seats.
  AND NOT EXISTS (
      SELECT 1 FROM seat other_seat
      WHERE other_seat.layout_id = p.layout_id AND other_seat.surface_id = p.id
        AND other_seat.section_id <> s.id
  )
  -- A null seat surface denotes the floor, outside this stand.
  AND NOT EXISTS (
      SELECT 1 FROM seat own_seat
      WHERE own_seat.section_id = s.id
        AND (own_seat.layout_id <> s.layout_id OR own_seat.surface_id IS NULL
             OR own_seat.surface_id <> p.id)
  );
