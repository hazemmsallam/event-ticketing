package com.eventticketing.reservation.dto;

import com.eventticketing.catalog.dto.SeatMapObject;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.VenuePresentation;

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
        List<TableAvailability> tables
) implements VenuePresentation {
    public EventSeatMapResponse(Long eventId, Long hallId, String hallName, boolean seated,
                                Integer layoutWidth, Integer layoutHeight, int totalSeats, long availableCount,
                                long reservedCount, long bookedCount, List<SeatAvailabilityResponse> seats,
                                List<SeatMapObject> layoutObjects, List<SectionAvailabilityResponse> sections,
                                List<PointItem> stagePoints, int maxTicketsPerBooking, boolean seatMap3d,
                                String venueStyle, long missingTicketCount) {
        this(eventId, hallId, hallName, seated, layoutWidth, layoutHeight, totalSeats, availableCount, reservedCount,
                bookedCount, seats, layoutObjects, sections, stagePoints, maxTicketsPerBooking, seatMap3d,
                venueStyle, missingTicketCount, List.of());
    }
}
