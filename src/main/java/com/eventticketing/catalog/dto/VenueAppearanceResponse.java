package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Both nullable fields are explicit so the editor can distinguish inheritance from an override. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record VenueAppearanceResponse(VenueAppearance settings, VenueAppearance inherited, Long layoutId, String name) {}
