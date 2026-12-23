package com.eventticketing.common.upload;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

@Repository
public class JdbcHallVideoStorage implements HallVideoStorage {
    // Persisted chunk geometry. Read one chunk per query, even for a full-file request.
    private static final int CHUNK_SIZE = 512 * 1024;
    private final JdbcTemplate jdbc;

    public JdbcHallVideoStorage(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public String store(long hallId, InputStream input, long size) throws IOException {
        String id = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("insert into hall_video_file (file_id, hall_id, size_bytes) values (?, ?, ?)", id, hallId, size);
        int part = 0;
        for (long remaining = size; remaining > 0; remaining -= CHUNK_SIZE) {
            int count = (int) Math.min(remaining, CHUNK_SIZE);
            byte[] data = input.readNBytes(count);
            if (data.length != count) throw new IOException("Incomplete video upload.");
            jdbc.update("insert into hall_video_chunk (file_id, part_no, content) values (?, ?, ?)", id, part++, data);
        }
        if (input.read() != -1) throw new IOException("Video size differs from the declared length.");
        return id;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void delete(String fileId) {
        jdbc.update("delete from hall_video_file where file_id = ?", fileId);
    }

    @Override
    public long size(String fileId) {
        return jdbc.query("select size_bytes from hall_video_file where file_id = ?",
                rs -> rs.next() ? rs.getLong(1) : -1L, fileId);
    }

    @Override
    public void write(String fileId, long offset, long length, OutputStream output) throws IOException {
        // Do not hold a database connection while waiting for a slow client to consume a chunk.
        while (length > 0) {
            int part = (int) (offset / CHUNK_SIZE);
            int start = (int) (offset % CHUNK_SIZE);
            int count = (int) Math.min(length, CHUNK_SIZE - start);
            byte[] data = jdbc.query("select content from hall_video_chunk where file_id = ? and part_no = ?",
                    rs -> rs.next() ? rs.getBytes(1) : null, fileId, part);
            if (data == null || data.length < start + count) throw new IOException("Video no longer available.");
            output.write(data, start, count);
            offset += count;
            length -= count;
        }
    }
}
