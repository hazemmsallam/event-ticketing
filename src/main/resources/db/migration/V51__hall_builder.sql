ALTER TABLE hall_layout ADD COLUMN hall_design JSON NULL;

INSERT INTO architecture_template (code,display_name,renderer_key,renderer_version,thumbnail)
VALUES ('CUSTOM_HALL','Hall Builder 3D','custom-hall',1,'custom');
INSERT INTO architecture_template_hall_type (template_code,hall_type)
VALUES ('CUSTOM_HALL','REGULAR');
