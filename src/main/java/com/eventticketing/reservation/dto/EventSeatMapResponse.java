package com.eventticketing.reservation.dto;

import com.eventticketing.catalog.dto.SeatMapObject;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.VenuePresentation;
import com.eventticketing.catalog.dto.ViewerBundle;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Live seat map for a seated event. The mobile client polls this to render which seats are
 * available, reserved or booked in near real time.
 */
public record EventSeatMapResponse(
        Long eventId,
        Long hallId,
        String hallName,
        boolean seated,
        Integer layoutWidth,
        Integer layoutHeight,
        int totalSeats,
        long availableCount,
        long reservedCount,
        long bookedCount,
        List<SeatAvailabilityResponse> seats,
        /**
         * Physical geometry. Only a matching offer in tables makes a table selectable by ID.
         */
        List<SeatMapObject> layoutObjects,
        /**
         * The hall's sections with live availability and geometry. Seated sections contain the
         * seats above; general-admission sections are selected as a whole with a quantity.
         */
        List<SectionAvailabilityResponse> sections,
        List<PointItem> stagePoints,
        int maxTicketsPerBooking,
        boolean seatMap3d,
        String venueStyle,
        long missingTicketCount,
        /** Complete table offers. Section counts exclude their chairs, totalSeats counts physical chairs. */
        List<TableAvailability> tables,
        com.eventticketing.catalog.domain.HallType hallType,
        String architectureTemplate,
        com.eventticketing.catalog.dto.VenueAppearance appearance,
        String rendererKey, Integer rendererVersion, boolean allowViewSwitch
) implements VenuePresentation {
    /** Shared by the price-only and full responses, so fetching can start before seats arrive. */
    @JsonProperty("viewerBundle")
    public String viewerBundle() {
        return ViewerBundle.select(seatMap3d, allowViewSwitch, rendererKey, rendererVersion);
    }

    public EventSeatMapResponse(Long eventId, Long hallId, String hallName, boolean seated,
                                Integer layoutWidth, Integer layoutHeight, int totalSeats, long availableCount,
                                long reservedCount, long bookedCount, List<SeatAvailabilityResponse> seats,
                                List<SeatMapObject> layoutObjects, List<SectionAvailabilityResponse> sections,
                                List<PointItem> stagePoints, int maxTicketsPerBooking, boolean seatMap3d,
                                String venueStyle, long missingTicketCount) {
        this(eventId, hallId, hallName, seated, layoutWidth, layoutHeight, totalSeats, availableCount, reservedCount,
                bookedCount, seats, layoutObjects, sections, stagePoints, maxTicketsPerBooking, seatMap3d,
                venueStyle, missingTicketCount, List.of(), null, null, null, null, null, false);
    }

    /**
     * Everything except the seats and the drawn shapes, which make up 99% of a stadium. Both are
     * null here, so that a client can tell this from a hall that has none and sends empty lists.
     */
    public EventSeatMapResponse withoutSeats() {
        return new EventSeatMapResponse(eventId, hallId, hallName, seated, layoutWidth, layoutHeight, totalSeats,
                availableCount, reservedCount, bookedCount, null, null, sections, stagePoints,
                maxTicketsPerBooking, seatMap3d, venueStyle, missingTicketCount, tables, hallType,
                architectureTemplate, appearance, rendererKey, rendererVersion, allowViewSwitch);
    }
}
