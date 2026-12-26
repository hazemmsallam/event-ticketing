package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.List;

/**
 * A hall section as returned to admin and customer clients: the dynamic name, booking mode,
 * capacity and boundary geometry. No price — that belongs to an event, not the venue; see
 * {@link com.eventticketing.reservation.dto.SectionAvailabilityResponse} for the priced view.
 */
public record SectionResponse(
        Long id,
        String name,
        SectionBookingMode bookingMode,
        Integer capacity,
        SectionShape shapeKind,
        List<PointItem> points,
        String color,
        BigDecimal serviceFeePerTicket,
        @JsonInclude(JsonInclude.Include.NON_NULL) SectionTiering tiering,
        @JsonInclude(JsonInclude.Include.NON_NULL) String surfaceKey,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) List<String> additionalSurfaceKeys
) {
    public SectionResponse(Long id, String name, SectionBookingMode bookingMode, Integer capacity, SectionShape shapeKind, List<PointItem> points, String color, BigDecimal serviceFeePerTicket, SectionTiering tiering, String surfaceKey) {
        this(id, name, bookingMode, capacity, shapeKind, points, color, serviceFeePerTicket, tiering, surfaceKey, null);
    }

    public static SectionResponse from(Section s) {
        return new SectionResponse(s.getId(), s.getName(), s.getBookingMode(),
                s.getCapacity(), s.getShapeKind(), s.getPoints(), s.getColor(), s.getServiceFeePerTicket(),
                s.presentationTiering(), s.surfaceKey(), s.additionalSurfaceKeys());
    }
}
