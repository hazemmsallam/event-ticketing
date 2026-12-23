package com.eventticketing.catalog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateHallLayoutRequest(@NotBlank @Size(max = 100) String name, boolean defaultLayout) {}
