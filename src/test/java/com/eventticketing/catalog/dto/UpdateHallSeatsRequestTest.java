package com.eventticketing.catalog.dto;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UpdateHallSeatsRequestTest {
    @Test
    void auditoriumSupportsBothFinishesAndPreservesStyleAndCanvasLimits() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String style : List.of("AUDITORIUM-GOLD", "AUDITORIUM-SILVER", "GOLD-GOLD", "ROSE-SILVER", "NIGHT-GOLD")) {
                var request = new UpdateHallSeatsRequest(320, 240, List.of(), null, null, null, style);
                assertThat(validator.validate(request)).as(style).isEmpty();
            }
            assertThat(validator.validate(new UpdateHallSeatsRequest(320, 240, List.of(), null, null))).isEmpty();
            for (String style : List.of("AUDITORIUM", "AUDITORIUM-BRONZE", "OTHER-GOLD", "AUDITORIUM-GOLD-EXTRA")) {
                var request = new UpdateHallSeatsRequest(320, 240, List.of(), null, null, null, style);
                assertThat(validator.validate(request)).as(style)
                        .extracting(error -> error.getPropertyPath().toString()).containsExactly("venueStyle");
            }
            var tooSmall = new UpdateHallSeatsRequest(319, 239, List.of(), null, null, null, "AUDITORIUM-GOLD");
            assertThat(validator.validate(tooSmall)).extracting(error -> error.getPropertyPath().toString())
                    .containsExactlyInAnyOrder("layoutWidth", "layoutHeight");
        }
    }
}
