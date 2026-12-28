package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.dto.LayoutObjectItem;
import com.eventticketing.catalog.dto.PresetSectionItem;
import com.eventticketing.catalog.dto.SectionItem;
import com.eventticketing.catalog.dto.SectionResponse;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.common.exception.BusinessRuleException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.Map;

import static com.eventticketing.catalog.domain.SectionBookingMode.GENERAL_ADMISSION;
import static com.eventticketing.catalog.domain.SectionBookingMode.SEATED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TieredSeatingTest {
    @Test
    void raisedFloorsAndStandsCarryAnExplicitStructureWithoutChangingLegacyProfiles() throws Exception {
        for (String mode : new String[]{"FLAT","TIERED"}) {
            var profile = new SectionTiering(mode, "INDOOR", 0, 9, 96, null, "SUSPENDED");
            TieredSeating.validate(SEATED, profile);
            assertThat(json.readValue(json.writeValueAsBytes(profile), SectionTiering.class)).isEqualTo(profile);
        }
        assertThat(json.writeValueAsString(stand)).doesNotContain("structure");
        for (String type : new String[]{"SUSPENDED","unknown"}) {
            assertThatThrownBy(() -> TieredSeating.validate(SEATED,
                    new SectionTiering("FLAT", null, null, null, 0, null, type)))
                    .isInstanceOf(BusinessRuleException.class);
        }
    }

    private final ObjectMapper json = new ObjectMapper();
    private final SectionTiering stand = new SectionTiering("TIERED", "OUTDOOR", -180, 7, 4, Map.of("2", 18));

    @Test
    void hallAndPresetRoundTripTheSameProfileAndLegacyEditsPreserveIt() throws Exception {
        var section = new Section();
        section.setBookingMode(SEATED);
        section.setName("VIP");
        section.setTiering(stand);
        String saved = json.writeValueAsString(SectionResponse.from(section));
        assertThat(json.readValue(saved, SectionItem.class).tiering()).isEqualTo(stand);
        assertThat(json.readValue(saved, PresetSectionItem.class).tiering()).isEqualTo(stand);
        var legacy = json.readValue("{\"name\":\"VIP\",\"bookingMode\":\"SEATED\"}", SectionItem.class);
        assertThat(TieredSeating.reconcile(SEATED, stand, legacy.tiering())).isEqualTo(stand);
        assertThat(TieredSeating.reconcile(SEATED, stand, new SectionTiering("FLAT", null, null, null, null, null))
                .mode()).isEqualTo("FLAT");
        assertThat(TieredSeating.reconcile(SEATED, stand, new SectionTiering("AUTO", null, null, null, null, null)))
                .isNull();
        assertThat(TieredSeating.reconcile(GENERAL_ADMISSION, stand, null)).isNull();
        assertThatThrownBy(() -> TieredSeating.reconcile(GENERAL_ADMISSION, null, stand))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void indoorIsTheDefaultAndMeasurementsIncludeBoundaryValues() {
        var options = new SectionTiering("TIERED", null, 180, 40, 200, Map.of("1", 0, "5000", 300));
        assertThat(TieredSeating.reconcile(SEATED, null, options).setting()).isEqualTo("INDOOR");
        TieredSeating.validate(SEATED, new SectionTiering("TIERED", "OUTDOOR", -180, 1, 0, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"mode", "setting", "angle", "rise", "base", "height", "level", "zero", "leadingZero"})
    void invalidTierSettingsCannotBeSaved(String field) {
        var options = new SectionTiering("mode".equals(field) ? "OTHER" : "TIERED",
                "setting".equals(field) ? "OTHER" : "INDOOR", "angle".equals(field) ? 181 : 0,
                "rise".equals(field) ? 0 : 5, "base".equals(field) ? 201 : 0,
                switch (field) {
                    case "height" -> Map.of("1", 301);
                    case "level" -> Map.of("5001", 0);
                    case "zero" -> Map.of("0", 1);
                    case "leadingZero" -> Map.of("02", 11);
                    default -> null;
                });
        assertThatThrownBy(() -> TieredSeating.validate(SEATED, options)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void missingMeasurementsFractionalValuesAndPresentationOnlyObjectsAreRejected() {
        assertThatThrownBy(() -> TieredSeating.validate(SEATED,
                new SectionTiering("TIERED", null, 0, null, 0, null))).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> json.readValue("{\"rise\":1.8}", SectionTiering.class))
                .isInstanceOf(JsonProcessingException.class);
        assertThatThrownBy(() -> json.readValue("{\"heights\":{\"1\":2.5}}", SectionTiering.class))
                .isInstanceOf(JsonProcessingException.class);
        assertThatThrownBy(() -> json.readValue("{\"objectType\":\"SEATING_TIERS\"}", LayoutObjectItem.class))
                .isInstanceOf(JsonProcessingException.class);
    }

    @Test
    void outdoorTerraceHasAnExplicitHeightForEveryLevel() throws Exception {
        var heights = new HashMap<String, Integer>();
        for (int i = 1; i <= 30; i++) heights.put(Integer.toString(i), 10 * i);
        var terrace = new SectionTiering("TERRACE", "OUTDOOR", 180, 10, 10, heights);
        var saved = json.readValue(json.writeValueAsString(terrace), SectionTiering.class);
        assertThat(TieredSeating.reconcile(GENERAL_ADMISSION, null, saved)).isEqualTo(terrace);
        assertThat(TieredSeating.reconcile(GENERAL_ADMISSION, terrace, null)).isEqualTo(terrace);
        assertThat(TieredSeating.reconcile(SEATED, terrace, null)).isNull();
        assertThatThrownBy(() -> TieredSeating.validate(SEATED, terrace))
                .isInstanceOf(BusinessRuleException.class);
        heights.put("31", 300);
        assertThatThrownBy(() -> TieredSeating.validate(GENERAL_ADMISSION, terrace))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void indoorTerraceOnlyAcceptsGeneralAdmissionAndAscendingLevels() throws Exception {
        var terrace = new SectionTiering("TERRACE", "INDOOR", 0, 8, 120, Map.of("1", 120, "2", 128));
        var saved = json.readValue(json.writeValueAsString(terrace), SectionTiering.class);
        assertThat(TieredSeating.reconcile(GENERAL_ADMISSION, null, saved)).isEqualTo(terrace);
        assertThatThrownBy(() -> TieredSeating.validate(SEATED, terrace)).isInstanceOf(BusinessRuleException.class);
        var reversed = new SectionTiering("TERRACE", "INDOOR", 0, 8, 120, Map.of("1", 120, "2", 112));
        assertThatThrownBy(() -> TieredSeating.validate(GENERAL_ADMISSION, reversed))
                .isInstanceOf(BusinessRuleException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"setting", "angle", "rise", "base", "height", "gap", "descending", "equal", "empty", "missing"})
    void invalidTerracesCannotBeSaved(String field) {
        var options = new SectionTiering("TERRACE", field.equals("setting") ? "INDOOR" : "OUTDOOR",
                field.equals("angle") ? 0 : -180, field.equals("rise") ? 0 : 6, field.equals("base") ? 201 : 0,
                switch (field) {
                    case "height" -> Map.of("1", 301);
                    case "gap" -> Map.of("1", 0, "3", 6);
                    case "descending" -> Map.of("1", 9, "2", 6);
                    case "equal" -> Map.of("1", 9, "2", 9);
                    case "empty" -> Map.of();
                    case "missing" -> null;
                    default -> Map.of("1", 0);
                });
        assertThatThrownBy(() -> TieredSeating.validate(GENERAL_ADMISSION, options))
                .isInstanceOf(BusinessRuleException.class);
    }
}
