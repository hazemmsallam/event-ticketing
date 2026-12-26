ALTER TABLE architecture_template_hall_type DROP CONSTRAINT chk_template_type;
ALTER TABLE architecture_template_hall_type ADD CONSTRAINT chk_template_type
    CHECK (hall_type IN ('REGULAR','AMPHITHEATER','STADIUM'));

INSERT INTO architecture_template (code,display_name,renderer_key,renderer_version,thumbnail)
VALUES ('STADIUM','Amman International Stadium','stadium',1,'stadium');
INSERT INTO architecture_template_hall_type (template_code,hall_type)
VALUES ('STADIUM','STADIUM'),('CUSTOM','STADIUM');
