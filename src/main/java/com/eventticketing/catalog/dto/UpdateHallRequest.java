package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.HallType;
import jakarta.validation.constraints.NotBlank;

/**
 * Updates venue metadata only. Omitted hallType keeps the current classification.
 */
public record UpdateHallRequest(
        @NotBlank String name,
        String address,
        HallType hallType,
        String googleMapsUrl
) {
    public UpdateHallRequest(String name, String address, HallType hallType) {
        this(name, address, hallType, null);
    }

    public UpdateHallRequest(String name, String address) {
        this(name, address, null);
    }
}
