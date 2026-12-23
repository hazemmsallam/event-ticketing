package com.eventticketing.catalog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Physical, layout-local structure. Seat IDs and prices belong to the seat and event respectively. */
public record StandItem(
        @NotNull @Pattern(regexp = "[A-Za-z0-9:_-]{1,64}") String key,
        @NotBlank @Size(max = 120) String name,
        @NotNull @Size(min = 3, max = 2000) List<@NotNull PointItem> points,
        @NotNull SectionTiering tiering
) {}
