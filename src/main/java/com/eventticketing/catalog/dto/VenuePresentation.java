package com.eventticketing.catalog.dto;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Relative to the trusted API origin. The version identifies the messaging contract. */
public interface VenuePresentation {
    boolean seatMap3d();
    boolean allowViewSwitch();

    record ViewerConfig(String defaultMode, List<String> modes) {}

    @JsonProperty("viewerConfig")
    default ViewerConfig viewerConfig() {
        String initial = seatMap3d() ? "3D" : "2D";
        return new ViewerConfig(initial, allowViewSwitch() ? List.of("2D", "3D") : List.of(initial));
    }

    @JsonProperty("viewerUrl")
    default String viewerUrl() {
        return "/viewer/v1/index.html";
    }

    @JsonProperty("viewerVersion")
    default Integer viewerVersion() {
        return 1;
    }
}
