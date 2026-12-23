package com.eventticketing.catalog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Full display order for the gallery. An empty list detaches the photos. */
public record UpdateHallImagesRequest(
        @NotNull @Size(max = UpdateHallImagesRequest.MAX_IMAGES) List<@NotBlank String> imageUrls
) {
    public static final int MAX_IMAGES = 10;
}
