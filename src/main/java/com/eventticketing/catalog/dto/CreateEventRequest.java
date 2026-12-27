package com.eventticketing.catalog.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.Set;

public record CreateEventRequest(
        @NotBlank @Size(max = 255) String name,
        @Size(max = 2000) String description,
        @Size(max = 80) String category,
        @Size(max = 500) String imageUrl,
        @Size(max = 200) String tagline,
        Boolean featured,
        Set<@Size(max = 60) String> tags,
        @NotNull Instant startAt,
        @NotNull Instant endAt,
        @NotNull Long organizerId,
        @NotNull Long hallId,
        /**
         * Ignored: an event's capacity is derived from its hall (seats plus general-admission
         * capacity). Still accepted so existing clients keep working.
         */
        @Deprecated @Min(1) Integer maxCapacity,
        @Min(1) Integer maxTicketsPerBooking,
        Boolean seatMap3d,
        @Min(1) Long layoutId,
        Boolean allowViewSwitch
) {
    public CreateEventRequest(String name, String description, String category, String imageUrl,
                              String tagline, Boolean featured, Set<String> tags, Instant startAt,
                              Instant endAt, Long organizerId, Long hallId, Integer maxCapacity,
                              Integer maxTicketsPerBooking, Boolean seatMap3d, Long layoutId) {
        this(name, description, category, imageUrl, tagline, featured, tags, startAt, endAt,
                organizerId, hallId, maxCapacity, maxTicketsPerBooking, seatMap3d, layoutId, null);
    }

    public CreateEventRequest(String name, String description, String category, String imageUrl,
                              String tagline, Boolean featured, Set<String> tags, Instant startAt,
                              Instant endAt, Long organizerId, Long hallId, Integer maxCapacity,
                              Integer maxTicketsPerBooking, Boolean seatMap3d) {
        this(name, description, category, imageUrl, tagline, featured, tags, startAt, endAt,
                organizerId, hallId, maxCapacity, maxTicketsPerBooking, seatMap3d, null);
    }

    public CreateEventRequest(String name, String description, String category, String imageUrl,
                              String tagline, Boolean featured, Set<String> tags, Instant startAt,
                              Instant endAt, Long organizerId, Long hallId, Integer maxCapacity) {
        this(name, description, category, imageUrl, tagline, featured, tags, startAt, endAt,
                organizerId, hallId, maxCapacity, null, null);
    }
}
