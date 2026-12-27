package com.eventticketing.catalog.service;

import com.eventticketing.catalog.dto.CreateEventRequest;
import com.eventticketing.catalog.dto.CreateHallLayoutRequest;
import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.CreateOrganizerRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.eventticketing.support.TestDatabase;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "BOOKING_ADMIN_KEY=appearance-test-only")
class VenueAppearanceIntegrationTest {
    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired HallService halls;
    @Autowired OrganizerService organizers;
    @Autowired EventService events;

    private static final String PROFILE = """
            {"finish":"ROSE","trim":"GOLD","lighting":"WARM","intensity":95,"upholstery":"EMERALD","stage":"VELVET"}
            """;

    private ResultActions asAdmin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Admin-Key", "appearance-test-only"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void allAppearanceEndpointsRejectMissingAndIncorrectAdminKeys() throws Exception {
        for (String path : List.of("/api/halls/1/appearance", "/api/events/1/appearance")) {
            for (var request : List.of(get(path), put(path).contentType(APPLICATION_JSON).content(PROFILE), delete(path))) {
                mvc.perform(request).andExpect(status().isUnauthorized());
                mvc.perform(request.header("X-Admin-Key", "wrong")).andExpect(status().isUnauthorized());
            }
        }
    }

    @Test
    void savesPerLayoutAndPerEventAndClearsBackToThePinnedLayout() throws Exception {
        Long root = halls.create(new CreateHallRequest("Theatre", "X", true, 1, 2, null, null)).id();
        String rootPath = "/api/halls/" + root + "/appearance";
        asAdmin(get(rootPath)).andExpect(status().isOk())
                .andExpect(jsonPath("$.settings").value(nullValue()))
                .andExpect(jsonPath("$.inherited").value(nullValue()));
        asAdmin(put(rootPath).contentType(APPLICATION_JSON).content(PROFILE)).andExpect(status().isOk());
        var copy = halls.createLayout(root, new CreateHallLayoutRequest("Evening", false), true);
        var event = createEvent(root, copy.id());
        String layoutPath = "/api/halls/" + copy.id() + "/appearance";
        String eventPath = "/api/events/" + event + "/appearance";
        String seats = "/api/events/" + event + "/seats";
        String finish = "$.layoutObjects[0].viewerData.appearance.finish";

        asAdmin(delete(rootPath)).andExpect(status().isOk()).andExpect(jsonPath("$.settings").value(nullValue()));
        asAdmin(get(layoutPath)).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Evening"))
                .andExpect(jsonPath("$.settings.finish").value("ROSE"));
        asAdmin(get(eventPath)).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Show"))
                .andExpect(jsonPath("$.layoutId").value(copy.id().intValue()))
                .andExpect(jsonPath("$.settings").value(nullValue()))
                .andExpect(jsonPath("$.inherited.finish").value("ROSE"));
        mvc.perform(get(seats)).andExpect(status().isOk()).andExpect(jsonPath(finish).value("ROSE"));

        asAdmin(put(eventPath).contentType(APPLICATION_JSON).content(PROFILE.replace("ROSE", "NIGHT")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.settings.finish").value("NIGHT"));
        asAdmin(put(eventPath).contentType(APPLICATION_JSON).content(PROFILE.replace("95", "95.5")))
                .andExpect(status().isBadRequest());
        halls.setDefaultLayout(copy.id());
        asAdmin(put(layoutPath).contentType(APPLICATION_JSON).content(PROFILE.replace("ROSE", "GOLD")))
                .andExpect(status().isOk());
        halls.setDefaultLayout(root);
        asAdmin(get(eventPath)).andExpect(status().isOk()).andExpect(jsonPath("$.settings.finish").value("NIGHT"))
                .andExpect(jsonPath("$.inherited.finish").value("GOLD"));
        mvc.perform(get(seats)).andExpect(status().isOk()).andExpect(jsonPath(finish).value("NIGHT"));
        asAdmin(delete(eventPath)).andExpect(status().isOk()).andExpect(jsonPath("$.settings").value(nullValue()))
                .andExpect(jsonPath("$.inherited.finish").value("GOLD"));
        mvc.perform(get(seats)).andExpect(status().isOk()).andExpect(jsonPath(finish).value("GOLD"));
        asAdmin(delete(layoutPath)).andExpect(status().isOk());
        mvc.perform(get(seats)).andExpect(status().isOk()).andExpect(jsonPath("$.layoutObjects").isEmpty());
    }

    @Test
    void rejectsGeneralAdmissionOnlyVenuesAndTheirEvents() throws Exception {
        Long hall = halls.create(new CreateHallRequest("Field", "Y", false, null, null, null, 20)).id();
        Long event = createEvent(hall, hall);
        for (var path : new String[]{"/api/halls/" + hall + "/appearance", "/api/events/" + event + "/appearance"}) {
            asAdmin(get(path)).andExpect(status().isUnprocessableEntity());
            asAdmin(put(path).contentType(APPLICATION_JSON).content(PROFILE)).andExpect(status().isUnprocessableEntity());
            asAdmin(delete(path)).andExpect(status().isUnprocessableEntity());
        }
    }

    private Long createEvent(Long hall, Long layout) {
        var organizer = organizers.create(new CreateOrganizerRequest("Producer", UUID.randomUUID() + "@example.com", null));
        var start = Instant.now().plus(2, ChronoUnit.DAYS);
        return events.create(new CreateEventRequest("Show", null, null, null, null, false, null,
                start, start.plus(1, ChronoUnit.HOURS), organizer.id(), hall, null, null, true, layout)).id();
    }
}
