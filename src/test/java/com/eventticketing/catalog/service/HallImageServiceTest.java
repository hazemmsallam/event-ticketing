package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Organizer;
import com.eventticketing.catalog.dto.EventResponse;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.UpdateHallImagesRequest;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.web.admin.HallController;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockMakers;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HallImageServiceTest {
    @TempDir Path directory;
    private final HallLayout hall = new HallLayout();
    private HallImageService service;

    @BeforeEach
    void setUp() {
        hall.setId(42L);
        hall.setCapacity(250);
        var halls = mock(HallLayoutRepository.class, withSettings().mockMaker(MockMakers.PROXY));
        when(halls.findByIdForUpdate(42L)).thenReturn(Optional.of(hall));
        service = new HallImageService(halls, directory.toString());
    }

    private String upload(int id, String extension) throws IOException {
        String filename = "%032x.%s".formatted(id, extension);
        Files.write(directory.resolve(filename), new byte[]{1, 2, 3});
        return "/uploads/" + filename;
    }

    private EventResponse event() {
        var event = new Event();
        event.setOrganizer(new Organizer());
        event.setLayout(hall);
        return EventResponse.from(event, List.of(), 10);
    }

    @Test
    void endpointReplacesTheGalleryInDisplayOrderAndClearsReferencesOnly() throws Exception {
        assertThat(HallResponse.from(hall).imageUrls()).isEmpty();
        assertThat(event().hall().imageUrls()).isEmpty();
        var urls = List.of(upload(4, "webp"), upload(1, "jpg"), upload(3, "gif"), upload(2, "png"));
        var mvc = MockMvcBuilders.standaloneSetup(new HallController(null, service)).build();
        mvc.perform(put("/api/halls/42/images").contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsBytes(new UpdateHallImagesRequest(urls))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrls[0]").value(urls.get(0)))
                .andExpect(jsonPath("$.imageUrls[3]").value(urls.get(3)))
                .andExpect(jsonPath("$.capacity").value(250));
        assertThat(event().hall().imageUrls()).containsExactlyElementsOf(urls);
        mvc.perform(put("/api/halls/42/images").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrls\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrls").isArray())
                .andExpect(jsonPath("$.imageUrls").isEmpty());
        assertThat(event().hall().imageUrls()).isEmpty();
        for (String url : urls) assertThat(directory.resolve(Path.of(url).getFileName())).isRegularFile();
    }

    @Test
    void rejectsMissingDuplicateOrUnsafePathsWithoutChangingTheGallery() throws IOException {
        String original = upload(10, "png");
        hall.setImageUrls(List.of(original));
        String filename = original.substring("/uploads/".length());
        Files.createDirectory(directory.resolve("b".repeat(32) + ".jpg"));
        for (String invalid : List.of(original, "", "https://example.com" + original, "/uploads/../" + filename,
                "/uploads/%2e%2e/" + filename, "/uploads/..\\" + filename, original + "?v=1", original + "#a",
                "/uploads/" + filename.toUpperCase(), "/uploads/" + "b".repeat(32) + ".jpg",
                "/uploads/" + "c".repeat(32) + ".webp", "/uploads/" + "d".repeat(32) + ".svg")) {
            assertThatThrownBy(() -> service.updateImages(42L, new UpdateHallImagesRequest(List.of(original, invalid))))
                    .isInstanceOf(BusinessRuleException.class);
        }
        assertThatThrownBy(() -> service.updateImages(42L, new UpdateHallImagesRequest(null)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.updateImages(42L, new UpdateHallImagesRequest(Collections.singletonList(null))))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(hall.getImageUrls()).containsExactly(original);
    }

    @Test
    void tenImagesAreAllowedButElevenAndAnUnknownHallAreRejected() throws IOException {
        var urls = new ArrayList<String>();
        for (int i = 0; i < 10; i++) urls.add(upload(i, "jpg"));
        var response = service.updateImages(42L, new UpdateHallImagesRequest(urls));
        urls.add(upload(10, "jpg"));
        assertThatThrownBy(() -> service.updateImages(42L, new UpdateHallImagesRequest(urls)))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(response.imageUrls()).hasSize(10);
        assertThat(hall.getImageUrls()).hasSize(10);
        assertThatThrownBy(() -> service.updateImages(99L, new UpdateHallImagesRequest(List.of())))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
