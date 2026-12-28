package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Organizer;
import com.eventticketing.catalog.dto.EventResponse;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.GlobalExceptionHandler;
import com.eventticketing.common.upload.HallVideoStorage;
import com.eventticketing.web.admin.HallVideoController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class HallVideoServiceTest {
    private static final String PATH = "/api/admin/halls/42/video";
    private static final String HEADER = "X-Admin-Key";
    private static final String KEY = "fixture";
    private static final String FILE_ID = "a".repeat(32);
    private static final String URL = "/uploads/" + FILE_ID + ".mp4";
    private static final byte[] MP4 = "\0\0\0\020ftypisom\0\0\0\0payload".getBytes(StandardCharsets.US_ASCII);
    private final HallLayout hall = new HallLayout();
    private final HallVideoStorage files = mock(HallVideoStorage.class, withSettings().mockMaker(MockMakers.PROXY));
    private HallVideoService service;
    private MockMvc mvc;

    @BeforeEach void setup() {
        hall.setId(42L);
        var halls = mock(HallLayoutRepository.class, withSettings().mockMaker(MockMakers.PROXY));
        when(halls.findById(42L)).thenReturn(Optional.of(hall));
        when(halls.findByIdForUpdate(42L)).thenReturn(Optional.of(hall));
        service = new HallVideoService(halls, files);
        mvc = MockMvcBuilders.standaloneSetup(new HallVideoController(service, KEY))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private JsonNode eventHall() {
        var event = new Event();
        event.setOrganizer(new Organizer());
        event.setLayout(hall);
        JsonNode result = new ObjectMapper().valueToTree(EventResponse.from(event, List.of(), 10));
        return result.get("hall");
    }

    private static MockMultipartFile clip() {
        return new MockMultipartFile("file", "hall.mp4", "video/mp4", MP4);
    }

    @Test void everyAdminMethodRequiresTheKey() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("{}").header(HEADER, "wrong"))
                .andExpect(status().isUnauthorized());
        mvc.perform(multipart(PATH).file(clip())).andExpect(status().isUnauthorized());
        mvc.perform(delete(PATH)).andExpect(status().isUnauthorized());
        verifyNoInteractions(files);
        assertThat(hall.getVideoRef()).isNull();
    }

    @Test void sourcesRoundTripWithoutExposingExternalUrlsOrChangingPhotos() throws Exception {
        hall.setImageUrls(List.of("photo"));
        mvc.perform(get(PATH).header(HEADER, KEY)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("{\"video\":null}"));
        assertThat(eventHall().has("videoUrl")).isFalse();
        when(files.store(eq(42L), any(), eq((long) MP4.length))).thenAnswer(call -> {
            assertThat(call.<InputStream>getArgument(1).readAllBytes()).isEqualTo(MP4);
            return FILE_ID;
        });
        mvc.perform(multipart(PATH).file(clip()).header(HEADER, KEY)).andExpect(status().isOk())
                .andExpect(jsonPath("$.video.type").value("SERVICE"))
                .andExpect(jsonPath("$.video.url").value(URL))
                .andExpect(jsonPath("$.video.videoId").doesNotExist());
        assertThat(eventHall().path("video").path("url").asText()).isEqualTo(URL);
        assertThat(eventHall().path("videoUrl").asText()).isEqualTo(URL);
        mvc.perform(put(PATH).header(HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"youtubeUrl\":\"https://youtu.be/Aa_Bb-12345?si=tracking\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.video.type").value("YOUTUBE"))
                .andExpect(jsonPath("$.video.videoId").value("Aa_Bb-12345"))
                .andExpect(jsonPath("$.video.url").doesNotExist());
        verify(files).delete(FILE_ID);
        assertThat(eventHall().path("video").path("videoId").asText()).isEqualTo("Aa_Bb-12345");
        assertThat(eventHall().has("videoUrl")).isFalse();
        mvc.perform(get(PATH).header(HEADER, KEY)).andExpect(jsonPath("$.video.type").value("YOUTUBE"));
        mvc.perform(delete(PATH).header(HEADER, KEY)).andExpect(status().isOk())
                .andExpect(content().json("{\"video\":null}"));
        assertThat(eventHall().path("video").isNull()).isTrue();
        assertThat(hall.getImageUrls()).containsExactly("photo");
    }

    @Test void parsesKnownYoutubeRoutesAndRejectsAmbiguousOrUntrustedLinks() {
        for (String url : List.of("https://youtu.be/Aa_Bb-12345", "https://www.youtube.com/watch?t=1&v=Aa_Bb-12345",
                "https://m.youtube.com/shorts/Aa_Bb-12345?si=abc", "https://youtube.com/live/Aa_Bb-12345/",
                "https://www.youtube-nocookie.com/embed/Aa_Bb-12345", "https://youtube.com/embed/Aa_Bb-12345")) {
            assertThat(HallVideoService.youtubeId(url)).isEqualTo("Aa_Bb-12345");
        }
        for (String url : List.of("http://youtu.be/Aa_Bb-12345", "https://youtube.com.example/watch?v=Aa_Bb-12345",
                "https://user@youtu.be/Aa_Bb-12345", "https://youtu.be:444/Aa_Bb-12345", "https://youtu.be/short",
                "https://youtube.com/watch?v=Aa_Bb-12345&v=Aa_Bb-12345", "https://youtu.be/Aa_Bb-12345/extra",
                "https://youtube.com/playlist?list=Aa_Bb-12345", "https://youtu.be/Aa_Bb-1234!", "not a URL")) {
            assertThatThrownBy(() -> service.youtube(42, url)).isInstanceOf(BusinessRuleException.class);
        }
        verifyNoInteractions(files);
    }

    @Test void invalidUploadNeverDeletesExistingMedia() throws Exception {
        hall.setVideoRef(new HallLayout.VideoRef(HallLayout.VideoRef.Type.SERVICE, FILE_ID));
        var tooLarge = mock(MultipartFile.class, withSettings().mockMaker(MockMakers.PROXY));
        when(tooLarge.getSize()).thenReturn(30L * 1024 * 1024 + 1);
        for (MultipartFile file : List.of(tooLarge, new MockMultipartFile("file", "x.jpg", "video/mp4", MP4),
                new MockMultipartFile("file", "x.mp4", "image/jpeg", MP4),
                new MockMultipartFile("file", "x.mp4", "video/mp4", new byte[20]),
                new MockMultipartFile("file", "x.mp4", "video/mp4", new byte[0]))) {
            assertThatThrownBy(() -> service.upload(42, file)).isInstanceOf(BusinessRuleException.class);
        }
        verify(tooLarge, never()).getInputStream();
        verifyNoInteractions(files);
        assertThat(service.get(42).url()).isEqualTo(URL);
        mvc.perform(delete(PATH).header(HEADER, KEY)).andExpect(status().isOk());
        verify(files).delete(FILE_ID);
    }
}
