-- Only the source and its identifier belong on the hall, never the media bytes.
ALTER TABLE hall ADD COLUMN video_ref JSON NULL;

CREATE TABLE hall_video_file (
    file_id    CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    hall_id    BIGINT NOT NULL,
    size_bytes INT UNSIGNED NOT NULL,
    PRIMARY KEY (file_id),
    UNIQUE KEY uq_video_hall (hall_id),
    CONSTRAINT fk_video_hall FOREIGN KEY (hall_id) REFERENCES hall(id) ON DELETE CASCADE
) ENGINE = InnoDB;

-- Split uploads so a 30 MiB clip never requires a 30 MiB MySQL packet.
CREATE TABLE hall_video_chunk (
    file_id  CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    part_no  SMALLINT UNSIGNED NOT NULL,
    content  MEDIUMBLOB NOT NULL,
    PRIMARY KEY (file_id, part_no),
    CONSTRAINT fk_video_chunk_file FOREIGN KEY (file_id) REFERENCES hall_video_file(file_id) ON DELETE CASCADE
) ENGINE = InnoDB;
