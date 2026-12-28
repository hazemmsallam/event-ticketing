package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.dto.SeatMapObject;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LayoutArchitectureTest {
    @Test void templateAndPaletteSurviveCloningAndLegacyTransport() {
        HallLayout hall = new HallLayout();
        hall.resizeCanvas(900, 600);
        hall.configureArchitecture("CULTURE_PALACE", "NIGHT-SILVER");
        HallLayout copy = HallLayoutCloner.copyOf(hall);
        assertThat(copy.legacyVenueStyle()).isEqualTo("AUDITORIUM-SILVER");
        var data = ((SeatMapObject.SeatingTiers) SeatMapObject.forHall(copy, true).getFirst()).viewerData();
        assertThat(data.architectureTemplate()).isEqualTo("CULTURE_PALACE");
        assertThat(data.baseStyle()).isEqualTo("NIGHT-SILVER");
        assertThat(SeatMapObject.forHall(copy, false)).isEmpty();
        copy.configureArchitecture("CUSTOM", null);
        assertThat(copy.legacyVenueStyle()).isEqualTo("NIGHT-SILVER");
        assertThat(hall.getArchitectureTemplate()).isEqualTo("CULTURE_PALACE");
    }

    @Test void oldRomanPayloadIsNormalizedAndExplicitTemplateWins() {
        HallLayout hall = new HallLayout();
        hall.configureArchitecture(null, "ROMAN-GOLD");
        assertThat(hall.getArchitectureTemplate()).isEqualTo("ROMAN_THEATRE");
        assertThat(hall.getVenueStyle()).isEqualTo("GOLD-GOLD");
        hall.configureArchitecture("STANDARD", "ROMAN-SILVER");
        assertThat(hall.legacyVenueStyle()).isEqualTo("GOLD-SILVER");
    }
}
