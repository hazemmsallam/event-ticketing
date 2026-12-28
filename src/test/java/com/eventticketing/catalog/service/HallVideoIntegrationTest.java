package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.upload.HallVideoStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import com.eventticketing.support.TestDatabase;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class HallVideoIntegrationTest {
    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired HallLayoutRepository halls;
    @Autowired HallService hallService;
    @Autowired HallVideoService videos;
    @Autowired HallVideoStorage files;
    @Autowired JdbcTemplate jdbc;

    @Test void chunkBoundariesRollbackReplacementAndHallDeletion() throws Exception {
        HallLayout hall = new HallLayout();
        hall.setName("Video hall");
        hall.setCapacity(50);
        long hallId = halls.saveAndFlush(hall).getId();
        int boundary = 512 * 1024;
        byte[] bytes = new byte[boundary + 5];
        ByteBuffer.wrap(bytes).putInt(16).put("ftypisom".getBytes(StandardCharsets.US_ASCII));
        for (int i = boundary - 4; i < bytes.length; i++) bytes[i] = (byte) i;

        var file = new MockMultipartFile("file", "hall.mp4", "video/mp4", bytes);
        var uploaded = videos.upload(hallId, file);
        assertThat(videos.get(hallId)).isEqualTo(uploaded);
        String id = halls.findById(hallId).orElseThrow().getVideoRef().id();
        assertThat(files.size(id)).isEqualTo(bytes.length);
        var body = new ByteArrayOutputStream();
        files.write(id, boundary - 4, 8, body);
        assertThat(body.toByteArray()).isEqualTo(Arrays.copyOfRange(bytes, boundary - 4, boundary + 4));

        var incomplete = new MockMultipartFile("file", "broken.mp4", "video/mp4", bytes) {
            @Override public long getSize() { return bytes.length + 1L; }
        };
        assertThatThrownBy(() -> videos.upload(hallId, incomplete)).isInstanceOf(BusinessRuleException.class);
        assertThat(videos.get(hallId)).isEqualTo(uploaded);
        assertThat(files.size(id)).isEqualTo(bytes.length);
        videos.youtube(hallId, "https://youtu.be/Aa_Bb-12345");
        assertThat(files.size(id)).isEqualTo(-1);
        assertThat(videos.get(hallId).videoId()).isEqualTo("Aa_Bb-12345");
        assertThat(jdbc.queryForObject("select count(*) from hall_video_chunk", Integer.class)).isZero();

        videos.upload(hallId, file);
        hallService.delete(hallId);
        assertThat(halls.findById(hallId)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from hall where id = ?", Integer.class, hallId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from hall_video_file", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from hall_video_chunk", Integer.class)).isZero();
    }
}
