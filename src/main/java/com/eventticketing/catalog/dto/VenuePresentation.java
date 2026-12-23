package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Relative to the trusted API origin. The version identifies the messaging contract. */
public interface VenuePresentation {
    boolean seatMap3d();

    @JsonProperty("viewerUrl")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    default String viewerUrl() {
        return seatMap3d() ? "/viewer/v1/index.html" : null;
    }

    @JsonProperty("viewerVersion")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    default Integer viewerVersion() {
        return seatMap3d() ? 1 : null;
    }
}
