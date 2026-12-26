-- Only the reserved canvas floor is implicit. Preserve all editor-created surfaces.
DELETE f FROM layout_surface f
WHERE f.surface_key = '@floor'
  AND NOT EXISTS (SELECT 1 FROM section s WHERE s.surface_id = f.id)
  AND NOT EXISTS (SELECT 1 FROM venue_table t WHERE t.surface_id = f.id)
  AND NOT EXISTS (SELECT 1 FROM seat c WHERE c.layout_id = f.layout_id
                  AND (c.surface_id IS NULL OR c.surface_id = f.id));
