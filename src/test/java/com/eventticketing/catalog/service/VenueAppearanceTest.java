package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.SeatMapObject;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.VenueAppearance;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VenueAppearanceTest {
    private final ObjectMapper json = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private static final String PROFILE = """
            {"finish":"GOLD","trim":"SILVER","lighting":"CONCERT","intensity":50,"upholstery":"NAVY","stage":"IVORY"}
            """;

    @Test
    void acceptsBothBoundariesButRejectsPartialProfilesUnknownAssetsAndCoercion() throws Exception {
        for (int value : List.of(50, 150)) {
            var body = PROFILE.replace("50", Integer.toString(value));
            var profile = json.readValue(body, VenueAppearance.class);
            assertThat(json.<JsonNode>valueToTree(profile)).isEqualTo(json.readTree(body));
        }
        for (var body : List.of(PROFILE.replace("GOLD", "gold"), PROFILE.replace("\"GOLD\"", "1"),
                PROFILE.replace("50", "49"), PROFILE.replace("50", "151"), PROFILE.replace("50", "80.5"),
                PROFILE.replace("50", "\"90\""), PROFILE.replace("50", "4294967396"),
                PROFILE.replace(",\"stage\":\"IVORY\"", ""), PROFILE.replace("IVORY", "/asset.png"),
                PROFILE.replace("}", ",\"texture\":\"/asset.png\"}"))) {
            assertThatThrownBy(() -> json.readValue(body, VenueAppearance.class))
                    .as(body).isInstanceOf(JsonProcessingException.class);
        }
    }

    @Test
    void onlyThreeDimensionalMapsCarryAppearanceAndTheyReuseTheTierOverlay() throws Exception {
        HallLayout hall = new HallLayout();
        hall.setSeated(true);
        var profile = json.readValue(PROFILE, VenueAppearance.class);
        assertThat(SeatMapObject.forHall(hall, true)).isEmpty();
        hall.setAppearance(profile);
        assertThat(SeatMapObject.forHall(hall, false)).isEmpty();
        assertThat(SeatMapObject.forHall(hall, true)).hasSize(1);

        Section section = new Section();
        section.setId(4L);
        section.setBookingMode(SectionBookingMode.SEATED);
        section.setTiering(new SectionTiering("FLAT", null, null, null, null, null));
        hall.addSection(section);
        var objects = SeatMapObject.forHall(hall, true);
        assertThat(objects).hasSize(1);
        JsonNode data = json.valueToTree(objects.getFirst());
        assertThat(data.path("objectType").asText()).isEqualTo("SEATING_TIERS");
        assertThat(data.at("/viewerData/sections/section:4/mode").asText()).isEqualTo("FLAT");
        assertThat(data.at("/viewerData/appearance")).isEqualTo(json.readTree(PROFILE));
        hall.setAppearance(null);
        JsonNode legacy = json.valueToTree(SeatMapObject.forHall(hall, true).getFirst());
        assertThat(legacy.path("viewerData").has("appearance")).isFalse();
    }

    @Test
    void clonedLayoutKeepsItsOwnProfileAndTheEventCanReturnToInheritance() throws Exception {
        HallLayout source = new HallLayout();
        source.setSeated(true);
        source.setAppearance(json.readValue(PROFILE, VenueAppearance.class));
        HallLayout copy = HallLayoutCloner.copyOf(source);
        Event event = new Event();
        event.setLayout(copy);
        assertThat(event.effectiveAppearance()).isEqualTo(source.getAppearance());
        source.setAppearance(null);
        event.setAppearance(json.readValue(PROFILE.replace("GOLD", "ROSE"), VenueAppearance.class));
        assertThat(event.effectiveAppearance().finish()).isEqualTo(VenueAppearance.Finish.ROSE);
        event.setAppearance(null);
        assertThat(event.effectiveAppearance().finish()).isEqualTo(VenueAppearance.Finish.GOLD);
    }
}
