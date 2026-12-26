package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.math.BigDecimal;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;

/**
 * One section in a full-hall reconcile ({@code PUT /api/halls/{id}/seats}). A null {@code id}
 * creates a new section; existing sections left out of the request are deleted (their seats are
 * detached, never their bookings). Geometry is the raw polygon {@code points}.
 *
 * <p>Carries no price: a hall describes the venue, and prices are set per event
 * ({@code PUT /api/events/{id}/pricing}).
 *
 * <p>As a convenience, a client may omit {@code points} and instead send a {@code shapeKind} preset
 * (CIRCLE, ELLIPSE, TRIANGLE, CURVE, RECTANGLE, SQUARE) together with a {@code shapeBox}; the server
 * then generates the boundary polygon (see {@link com.eventticketing.catalog.service.ShapePoints}).
 * Explicit {@code points} always win, so POLYGON/FREEFORM boundaries keep working unchanged.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SectionItem(
        Long id,
        @NotBlank String name,
        @NotNull SectionBookingMode bookingMode,
        /** Required for GENERAL_ADMISSION; ignored (derived from seats) for SEATED. */
        Integer capacity,
        SectionShape shapeKind,
        List<PointItem> points,
        /** Bounding box + rotation used to generate {@code points} from {@code shapeKind} when
         * {@code points} is empty. Ignored when explicit points are supplied. */
        ShapeBox shapeBox,
        String color,
        String clientKey,
        @DecimalMin("0.00") @Digits(integer = 9, fraction = 2) BigDecimal serviceFeePerTicket,
        /** Null preserves an existing seated section's settings. AUTO explicitly clears them. */
        SectionTiering tiering,
        /** Null preserves an existing link. An empty string explicitly chooses the canvas floor. */
        String surfaceKey,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) List<String> additionalSurfaceKeys
) {
    public SectionItem(Long id, String name, SectionBookingMode bookingMode, Integer capacity, SectionShape shapeKind, List<PointItem> points, ShapeBox shapeBox, String color, String clientKey, BigDecimal serviceFeePerTicket, SectionTiering tiering, String surfaceKey) {
        this(id, name, bookingMode, capacity, shapeKind, points, shapeBox, color, clientKey, serviceFeePerTicket, tiering, surfaceKey, null);
    }

    public SectionItem(Long id, String name, SectionBookingMode bookingMode, Integer capacity,
                       SectionShape shapeKind, List<PointItem> points, ShapeBox shapeBox, String color,
                       String clientKey, BigDecimal fee, SectionTiering tiering) {
        this(id, name, bookingMode, capacity, shapeKind, points, shapeBox, color, clientKey, fee, tiering, null);
    }

    public SectionItem(Long id, String name, SectionBookingMode bookingMode, Integer capacity,
                       SectionShape shapeKind, List<PointItem> points, ShapeBox shapeBox, String color,
                       String clientKey, BigDecimal serviceFeePerTicket) {
        this(id, name, bookingMode, capacity, shapeKind, points, shapeBox, color, clientKey, serviceFeePerTicket, null);
    }

    public SectionItem(Long id, String name, SectionBookingMode bookingMode, Integer capacity,
                       SectionShape shapeKind, List<PointItem> points, ShapeBox shapeBox, String color) {
        this(id, name, bookingMode, capacity, shapeKind, points, shapeBox, color, null, null);
    }
}
