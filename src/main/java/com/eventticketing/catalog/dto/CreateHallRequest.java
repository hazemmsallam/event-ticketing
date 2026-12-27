package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.domain.SeatNumberingScheme;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * A seated hall starts empty unless rows and columns are supplied to generate a grid.
 * For a non-seated hall provide {@code capacity}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateHallRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 255) String address,
        boolean seated,
        Integer numRows,
        Integer numColumns,
        SeatNumberingScheme numberingScheme,
        Integer capacity,
        HallType hallType,
        String googleMapsUrl
) {
    public CreateHallRequest(String name, String address, boolean seated, Integer numRows, Integer numColumns, SeatNumberingScheme numberingScheme, Integer capacity, HallType hallType) {
        this(name, address, seated, numRows, numColumns, numberingScheme, capacity, hallType, null);
    }

    public CreateHallRequest(String name, String address, boolean seated, Integer numRows, Integer numColumns,
                             SeatNumberingScheme numberingScheme, Integer capacity) {
        this(name, address, seated, numRows, numColumns, numberingScheme, capacity, null);
    }
}
