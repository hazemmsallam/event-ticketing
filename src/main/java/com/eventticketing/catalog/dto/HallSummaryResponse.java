package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.HallType;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record HallSummaryResponse(
        Long id,
        String name,
        String address,
        String googleMapsUrl,
        int capacity,
        boolean seated,
        List<String> imageUrls,
        HallVideo video,
        Long defaultLayoutId,
        HallType hallType
) {
    public static HallSummaryResponse from(HallLayout h) {
        var venue = h.venue();
        return new HallSummaryResponse(venue.getId(), venue.getName(), venue.getAddress(), venue.getGoogleMapsUrl(), h.getCapacity(),
                h.isSeated(), venue.getImageUrls(), HallVideo.from(venue.getVideoRef()), venue.preferredLayoutId(),
                venue.getHallType());
    }

    /** Older clients accept only a direct MP4 upload path. */
    @JsonProperty("videoUrl")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String videoUrl() {
        return video == null ? null : video.url();
    }
}
