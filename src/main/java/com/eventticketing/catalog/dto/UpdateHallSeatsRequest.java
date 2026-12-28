package com.eventticketing.catalog.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Full desired seat set for a seated hall. The service reconciles it against the current seats:
 * creating new entries, updating existing ones, and deleting those left out.
 */
public record UpdateHallSeatsRequest(
        @NotNull @Min(320) Integer layoutWidth,
        @NotNull @Min(240) Integer layoutHeight,
        /** An empty list is valid for a room that has no seats yet. */
        @NotNull @Valid List<SeatEditItem> seats,
        /**
         * Full desired set of layout objects (tables, …). {@code null} leaves the
         * hall's existing objects untouched (older clients that don't manage tables); an empty
         * list clears them; otherwise the service reconciles create/update/delete like seats.
         */
        @Valid List<LayoutObjectItem> layoutObjects,
        /**
         * Full desired set of hall sections. {@code null} leaves existing sections untouched; a
         * list (possibly empty) is reconciled create/update/delete. Seats reference these by
         * {@link SeatEditItem#sectionKey()} matching the submitted section client key.
         */
        @Valid List<SectionItem> sections,
        /** Omitted/null keeps the stage. An empty list restores the default. */
        List<PointItem> stagePoints,
        @jakarta.validation.constraints.Pattern(regexp = "(GOLD|ROSE|NIGHT|AUDITORIUM|ROMAN)-(GOLD|SILVER)") String venueStyle,
        /** Acknowledges the impact on linked events. Never skips reservation or inventory checks. */
        Boolean confirmTableChanges,
        /** Omit to keep the physical plan. An explicit list replaces it. */
        @Valid @jakarta.validation.constraints.Size(max = 500)
        List<@NotNull StandItem> stands,
        @jakarta.validation.constraints.Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}")
        String architectureTemplate,
        /** Choices of the stadium builder. Omitted/null keeps the saved ones while the template stays the same. */
        StadiumDesign stadiumDesign,
        @Valid HallDesign hallDesign,
        /** One save only. Keys of existing surfaces the operator explicitly agreed to delete. */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        @jakarta.validation.constraints.Size(max = 500)
        List<@NotNull @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9:_-]{1,64}") String> confirmedRemovedSurfaceKeys
) {
    public UpdateHallSeatsRequest(Integer width, Integer height, List<SeatEditItem> seats,
                                  List<LayoutObjectItem> objects, List<SectionItem> sections,
                                  List<PointItem> stagePoints, String venueStyle, Boolean confirmTableChanges,
                                  List<StandItem> stands, String architectureTemplate, StadiumDesign stadiumDesign,
                                  HallDesign hallDesign) {
        this(width, height, seats, objects, sections, stagePoints, venueStyle, confirmTableChanges, stands,
                architectureTemplate, stadiumDesign, hallDesign, null);
    }

    public UpdateHallSeatsRequest(Integer width, Integer height, List<SeatEditItem> seats,
                                  List<LayoutObjectItem> objects, List<SectionItem> sections,
                                  List<PointItem> stagePoints, String venueStyle, Boolean confirmTableChanges,
                                  List<StandItem> stands, String architectureTemplate, StadiumDesign stadiumDesign) {
        this(width, height, seats, objects, sections, stagePoints, venueStyle, confirmTableChanges, stands,
                architectureTemplate, stadiumDesign, null);
    }

    public UpdateHallSeatsRequest(Integer width, Integer height, List<SeatEditItem> seats,
                                  List<LayoutObjectItem> objects, List<SectionItem> sections,
                                  List<PointItem> stagePoints, String venueStyle, Boolean confirmTableChanges,
                                  List<StandItem> stands, String architectureTemplate) {
        this(width, height, seats, objects, sections, stagePoints, venueStyle, confirmTableChanges, stands,
                architectureTemplate, null);
    }

    public UpdateHallSeatsRequest(Integer width, Integer height, List<SeatEditItem> seats,
                                  List<LayoutObjectItem> objects, List<SectionItem> sections,
                                  List<PointItem> stagePoints, String venueStyle, Boolean confirmTableChanges,
                                  List<StandItem> stands) {
        this(width, height, seats, objects, sections, stagePoints, venueStyle, confirmTableChanges, stands, null);
    }

    public UpdateHallSeatsRequest(Integer width, Integer height, List<SeatEditItem> seats,
                                  List<LayoutObjectItem> objects, List<SectionItem> sections,
                                  List<PointItem> stagePoints, String venueStyle, Boolean confirmTableChanges) {
        this(width, height, seats, objects, sections, stagePoints, venueStyle, confirmTableChanges, null);
    }

    public UpdateHallSeatsRequest(Integer width, Integer height, List<SeatEditItem> seats,
                                  List<LayoutObjectItem> objects, List<SectionItem> sections,
                                  List<PointItem> stagePoints, String venueStyle) {
        this(width, height, seats, objects, sections, stagePoints, venueStyle, null);
    }

    public UpdateHallSeatsRequest(Integer width, Integer height, List<SeatEditItem> seats,
                                  List<LayoutObjectItem> objects, List<SectionItem> sections) {
        this(width, height, seats, objects, sections, null, null);
    }
}
