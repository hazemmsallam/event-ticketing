package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.HallType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Updates venue metadata only. Omitted hallType keeps the current classification.
 */
public record UpdateHallRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 255) String address,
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
