-- One physical section per surface. Refuse ambiguous inventory before changing persisted data.
CREATE TEMPORARY TABLE v48_guard (violations BIGINT NOT NULL CHECK (violations = 0));
INSERT INTO v48_guard
SELECT COUNT(*) FROM section_admission_block
UNION ALL SELECT COUNT(*) FROM section s WHERE s.surface_id IS NULL AND
    (s.booking_mode <> 'SEATED' OR NOT EXISTS (SELECT 1 FROM seat c WHERE c.section_id=s.id))
UNION ALL SELECT COUNT(*) FROM seat c LEFT JOIN section s ON s.id=c.section_id
    WHERE s.id IS NULL OR c.layout_id<>s.layout_id OR c.surface_id IS NULL
       OR (s.surface_id IS NOT NULL AND c.surface_id<>s.surface_id)
UNION ALL SELECT COUNT(*) FROM venue_table t LEFT JOIN section s ON s.id=t.section_id
    WHERE s.id IS NULL OR s.surface_id IS NULL OR t.surface_id<>s.surface_id
UNION ALL SELECT COUNT(*) FROM (SELECT event_id,section_id FROM event_pricing
    GROUP BY event_id,section_id HAVING COUNT(*)>1) duplicates
UNION ALL SELECT COUNT(*) FROM (SELECT c.surface_id FROM seat c JOIN section s ON s.id=c.section_id
    GROUP BY c.surface_id HAVING COUNT(DISTINCT c.section_id)>1 AND COUNT(s.surface_id)<COUNT(*)) ambiguous;
DROP TEMPORARY TABLE v48_guard;

CREATE TEMPORARY TABLE v48_split AS
SELECT section_id,surface_id,ROW_NUMBER() OVER(PARTITION BY section_id ORDER BY surface_id) AS part,
       COUNT(*) OVER(PARTITION BY section_id) AS parts
FROM (SELECT DISTINCT c.section_id,c.surface_id FROM seat c JOIN section s ON c.section_id=s.id
      WHERE s.surface_id IS NULL) members;
ALTER TABLE v48_split ADD COLUMN target_id BIGINT, ADD PRIMARY KEY(section_id,surface_id);
SET @v48_max=(SELECT COALESCE(MAX(id),0) FROM section);
UPDATE v48_split m JOIN (SELECT section_id,surface_id,ROW_NUMBER() OVER(ORDER BY section_id,surface_id) AS seq
    FROM (SELECT DISTINCT c.section_id,c.surface_id FROM seat c JOIN section s ON c.section_id=s.id
          WHERE s.surface_id IS NULL) source_rows) n USING(section_id,surface_id)
    SET m.target_id=IF(m.part=1,m.section_id,@v48_max+n.seq);
INSERT INTO section(id,version,created_at,updated_at,layout_id,name,booking_mode,shape_kind,points,color,service_fee_per_ticket,surface_id)
SELECT m.target_id,0,NOW(6),NOW(6),s.layout_id,CONCAT(LEFT(s.name,70),' #',m.part),s.booking_mode,
       'POLYGON',f.points,s.color,s.service_fee_per_ticket,f.id
FROM v48_split m JOIN section s ON s.id=m.section_id JOIN layout_surface f ON f.id=m.surface_id WHERE m.part>1;
INSERT INTO event_pricing(version,created_at,updated_at,event_id,price,section_id)
SELECT 0,NOW(6),NOW(6),p.event_id,p.price,m.target_id
FROM event_pricing p JOIN v48_split m ON p.section_id=m.section_id WHERE m.part>1;
UPDATE section s JOIN v48_split m ON s.id=m.section_id JOIN layout_surface f ON f.id=m.surface_id
SET s.surface_id=f.id,s.points=f.points,s.shape_kind='POLYGON',s.tiering=NULL,
    s.name=IF(m.parts>1,CONCAT(LEFT(s.name,70),' #1'),s.name) WHERE m.part=1;
UPDATE seat c JOIN v48_split m ON c.section_id=m.section_id AND c.surface_id=m.surface_id
SET c.section_id=m.target_id WHERE m.part>1;
DROP TEMPORARY TABLE v48_split;

ALTER TABLE event_pricing ADD CONSTRAINT uq_event_section_price UNIQUE(event_id,section_id);
ALTER TABLE section MODIFY surface_id BIGINT NOT NULL;
ALTER TABLE seat DROP FOREIGN KEY fk_seat_layout_surface, DROP FOREIGN KEY fk_seat_section;
ALTER TABLE venue_table DROP FOREIGN KEY fk_venue_table_surface, DROP FOREIGN KEY fk_venue_table_section;
ALTER TABLE seat DROP COLUMN surface_id, MODIFY section_id BIGINT NOT NULL,
    ADD CONSTRAINT fk_seat_section_layout FOREIGN KEY(layout_id,section_id) REFERENCES section(layout_id,id);
ALTER TABLE venue_table DROP COLUMN surface_id, MODIFY section_id BIGINT NOT NULL,
    ADD CONSTRAINT fk_table_section_layout FOREIGN KEY(layout_id,section_id) REFERENCES section(layout_id,id);
DROP TABLE section_admission_block;
