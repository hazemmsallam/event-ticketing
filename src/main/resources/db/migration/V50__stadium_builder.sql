-- A stadium assembled in the admin. Its own renderer draws it from the choices saved with the layout.
ALTER TABLE hall_layout ADD COLUMN stadium_design JSON NULL;

INSERT INTO architecture_template (code,display_name,renderer_key,renderer_version,thumbnail)
VALUES ('CUSTOM_STADIUM','Custom stadium','custom-stadium',1,'custom-stadium');
INSERT INTO architecture_template_hall_type (template_code,hall_type)
VALUES ('CUSTOM_STADIUM','STADIUM');
