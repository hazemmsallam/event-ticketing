package com.eventticketing.catalog.service;

import com.eventticketing.catalog.dto.CreateEventRequest;
import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.CreateOrganizerRequest;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.UpdateHallRequest;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CatalogLengthTest {
    @Test void rejectsOverlongInputBeforeItReachesMysql() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (var type : new Class<?>[]{CreateEventRequest.class, CreateHallRequest.class,
                    UpdateHallRequest.class, CreateOrganizerRequest.class}) {
                assertThat(validator.validateValue(type, "name", "س".repeat(255))).isEmpty();
                assertThat(validator.validateValue(type, "name", "س".repeat(256))).isNotEmpty();
            }
            assertThat(validator.validateValue(CreateEventRequest.class, "description", "a".repeat(2000))).isEmpty();
            assertThat(validator.validateValue(CreateEventRequest.class, "description", "a".repeat(2001))).isNotEmpty();
            assertThat(validator.validateValue(SeatEditItem.class, "rowLabel", "S10-10R1")).isEmpty();
            assertThat(validator.validateValue(SeatEditItem.class, "rowLabel", "S10-10R10")).isNotEmpty();
            assertThat(validator.validateValue(SeatEditItem.class, "label", "a".repeat(17))).isNotEmpty();
        }
    }
}
