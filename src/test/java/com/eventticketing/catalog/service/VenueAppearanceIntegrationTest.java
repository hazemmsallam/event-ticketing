package com.eventticketing.catalog.service;

import com.eventticketing.catalog.dto.CreateEventRequest;
import com.eventticketing.catalog.dto.CreateHallLayoutRequest;
import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.CreateOrganizerRequest;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.dto.PricingItem;
import com.eventticketing.catalog.dto.SetEventPricingRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.math.BigDecimal;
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

import static org.assertj.core.api.Assertions.assertThat;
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
    @Autowired com.eventticketing.catalog.repository.HallLayoutRepository layouts;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void treadGeometryRoundTripsOutsideLegacyJsonAndExpiresOnOldEditorSave() throws Exception {
        var id = halls.create(new CreateHallRequest("Treads", "X", true, 1, 2, null, null)).id();
        var layout = layouts.findById(id).orElseThrow();
        var mapper = new ObjectMapper();
        var design = mapper.readValue("""
                {"version":2,"revision":5,"state":{"shape":"rect","w":15,"l":15,"h":7,"look":"classic",
                 "stage":{"form":"none","w":6,"u":0,"v":0},"items":[]},
                 "ring":[{"x":0,"z":0},{"x":10,"z":0},{"x":0,"z":10}],
                 "scene":{"look":"classic","height":7,"props":[],"outline":[{"x":0,"y":0},{"x":300,"y":0},{"x":0,"y":300}],
                 "treadFrames":{"hall-rear":{"dx":10,"dy":15,"inner":180,"pitch":22.8,"turn":0.007}}}}
                """, com.eventticketing.catalog.dto.HallDesign.class);
        layout.setHallDesign(design);
        layouts.saveAndFlush(layout);
        var stored = jdbc.queryForObject("SELECT hall_design FROM hall_layout WHERE id=?", String.class, id);
        assertThat(mapper.readTree(stored).path("scene").has("treadFrames")).isFalse();
        assertThat(layouts.findById(id).orElseThrow().getHallDesign()).isEqualTo(design);
        jdbc.update("UPDATE hall_layout SET hall_design=JSON_SET(hall_design,'$.revision',6) WHERE id=?", id);
        var edited = layouts.findById(id).orElseThrow();
        assertThat(edited.getHallDesign().scene().treadFrames()).isNull();
        edited.setHallDesign(edited.getHallDesign().nextRevision());
        layouts.saveAndFlush(edited);
        assertThat(jdbc.queryForObject("SELECT hall_tread_frames IS NULL FROM hall_layout WHERE id=?", Boolean.class, id))
                .isTrue();
    }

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

    @Test void builderCanExplicitlyReplaceSeatsWithAdmissionAndAnEmptyPartition() throws Exception {
        Long id = halls.create(new CreateHallRequest("Mixed room", null, true, null, null, null, null)).id();
        var mapper = new ObjectMapper();
        var request = (ObjectNode) mapper.readTree("""
            {"layoutWidth":800,"layoutHeight":600,"stagePoints":[],"architectureTemplate":"CUSTOM_HALL",
             "hallDesign":{"version":2,"revision":0,"state":{"shape":"rect","w":30,"l":20,"h":7,
               "look":"classic","stage":{"form":"none","w":6,"u":0,"v":0},"items":[]},
               "ring":[{"x":0,"z":0},{"x":30,"z":0},{"x":30,"z":20},{"x":0,"z":20}],
               "scene":{"look":"classic","height":7,"props":[],
                 "outline":[{"x":0,"y":0},{"x":720,"y":0},{"x":720,"y":480},{"x":0,"y":480}]}},
             "stands":[{"key":"hall-floor","name":"Floor","type":"FLAT","steps":0,"tiering":{"mode":"FLAT"},
               "points":[{"x":10,"y":10},{"x":600,"y":10},{"x":600,"y":300},{"x":10,"y":300}]}],
             "sections":[{"name":"A","surfaceKey":"hall-floor","clientKey":"a","shapeKind":"POLYGON","bookingMode":"SEATED",
               "points":[{"x":20,"y":20},{"x":250,"y":20},{"x":250,"y":250},{"x":20,"y":250}]},
               {"name":"B","surfaceKey":"hall-floor","clientKey":"b","shapeKind":"POLYGON","bookingMode":"EMPTY",
               "points":[{"x":300,"y":20},{"x":550,"y":20},{"x":550,"y":250},{"x":300,"y":250}]}],
             "layoutObjects":[],"seats":[{"label":"A1","rowLabel":"A","rowIndex":1,"seatNumber":1,
               "layoutX":100,"layoutY":100,"layoutWidth":10,"layoutHeight":10,"rotationDegrees":0,
               "sectionKey":"a","standKey":"hall-floor"}]}
            """);
        var saved = halls.updateSeats(id, mapper.treeToValue(request, UpdateHallSeatsRequest.class));
        ((ObjectNode)request.get("hallDesign")).put("revision", saved.hallDesign().revision());
        request.putArray("seats");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                halls.updateSeats(id, mapper.treeToValue(request, UpdateHallSeatsRequest.class)))
                .hasMessage("An empty layout cannot replace existing seats.");
        ((ObjectNode)request.at("/sections/0")).put("bookingMode","GENERAL_ADMISSION").put("capacity",50);
        var updated = halls.updateSeats(id, mapper.treeToValue(request, UpdateHallSeatsRequest.class));
        assertThat(updated.seats()).isEmpty();
        assertThat(updated.sections()).extracting(s -> s.bookingMode().name())
                .containsExactlyInAnyOrder("GENERAL_ADMISSION", "EMPTY");
        assertThat(updated.capacity()).isEqualTo(50);
    }

    @Test void removingPricedTableSectionKeepsOtherSeatsAndPrices() throws Exception {
        Long layout = halls.create(new CreateHallRequest("Dinner", null, true, null, null, null, null)).id();
        var mapper = new ObjectMapper();
        var initial = mapper.readValue("""
            {"layoutWidth":800,"layoutHeight":600,
             "stands":[{"key":"flat","name":"Floor","type":"FLAT","steps":0,"tiering":{"mode":"FLAT"},
                        "points":[{"x":0,"y":0},{"x":600,"y":0},{"x":600,"y":300},{"x":0,"y":300}]}],
             "sections":[{"name":"A","surfaceKey":"flat","clientKey":"a","shapeKind":"POLYGON","bookingMode":"SEATED","color":"#112233",
                          "points":[{"x":0,"y":0},{"x":250,"y":0},{"x":250,"y":250},{"x":0,"y":250}]},
                         {"name":"B","surfaceKey":"flat","clientKey":"b","shapeKind":"POLYGON","bookingMode":"SEATED","color":"#112233",
                          "points":[{"x":300,"y":0},{"x":550,"y":0},{"x":550,"y":250},{"x":300,"y":250}]}],
             "layoutObjects":[{"objectType":"TABLE","shape":"RECTANGLE","tableKey":"t","sectionKey":"a","label":"T",
               "layoutX":100,"layoutY":50,"layoutWidth":70,"layoutDepth":40,"layoutZ":0,"objectHeight":30,"rotationDegrees":0,
               "guestCapacity":1,"sellingMode":"INDIVIDUAL_SEATS","ticketMode":"PER_SEAT"}],
             "seats":[{"label":"A1","rowLabel":"A","rowIndex":1,"seatNumber":1,"layoutX":115,"layoutY":110,
                       "layoutWidth":12,"layoutHeight":10,"rotationDegrees":0,"sectionKey":"a","standKey":"flat","tableKey":"t"},
                      {"label":"B1","rowLabel":"B","rowIndex":1,"seatNumber":1,"layoutX":350,"layoutY":110,
                       "layoutWidth":12,"layoutHeight":10,"rotationDegrees":0,"sectionKey":"b","standKey":"flat","tableKey":""}]}
            """, UpdateHallSeatsRequest.class);
        var saved = halls.updateSeats(layout, initial);
        var event = createEvent(layout, layout);
        events.setPricing(event, new SetEventPricingRequest(saved.sections().stream()
                .map(s -> new PricingItem(s.id(), BigDecimal.TEN)).toList()));
        ObjectNode request = mapper.valueToTree(initial);
        request.putArray("layoutObjects");
        for (String field : List.of("seats", "sections")) {
            var rows = (ArrayNode) request.get(field);
            rows.remove(0);
            ((ObjectNode)rows.get(0)).put("id",
                    field.equals("seats") ? saved.seats().getLast().id() : saved.sections().getLast().id());
        }
        halls.updateSeats(layout, mapper.treeToValue(request, initial.getClass()));
        var actual = halls.get(layout);
        assertThat(actual.layoutObjects()).isEmpty();
        assertThat(actual.sections()).hasSize(1);
        assertThat(actual.seats().getFirst().id()).isEqualTo(saved.seats().getLast().id());
        assertThat(events.get(event).pricing()).hasSize(1);
    }

    private Long createEvent(Long hall, Long layout) {
        var organizer = organizers.create(new CreateOrganizerRequest("Producer", UUID.randomUUID() + "@example.com", null));
        var start = Instant.now().plus(2, ChronoUnit.DAYS);
        return events.create(new CreateEventRequest("Show", null, null, null, null, false, null,
                start, start.plus(1, ChronoUnit.HOURS), organizer.id(), hall, null, null, true, layout)).id();
    }
}
