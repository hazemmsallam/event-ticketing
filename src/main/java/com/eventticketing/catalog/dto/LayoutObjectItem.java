package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.TableShape;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * One layout object (e.g. a table) in a full-hall reconcile
 * ({@code PUT /api/halls/{id}/seats}). A null {@code id} creates a new object; a non-null id
 * updates the matching one. Existing objects whose id is absent from the request are deleted.
 *
 * <p>Shape-specific dimensions map onto the footprint as: square → {@code layoutWidth} ==
 * {@code layoutDepth} (size); rectangle → {@code layoutWidth} (width) and {@code layoutDepth}
 * (length); circle → {@code layoutWidth} == {@code layoutDepth} (diameter); triangle and curve →
 * {@code layoutWidth} and {@code layoutDepth} are the independent sides of the bounding box the
 * footprint is inscribed in.
 */
public record LayoutObjectItem(
        Long id,
        /** Defaults to {@link LayoutObjectType#TABLE} when omitted. */
        LayoutObjectType objectType,
        /** Required for tables and screens; screens must use RECTANGLE. */
        TableShape shape,
        String label,
        @NotNull @Min(0) Integer layoutX,
        @NotNull @Min(0) Integer layoutY,
        @NotNull @Min(0) @Max(400) Integer layoutZ,
        @NotNull @Min(-180) @Max(180) Integer rotationDegrees,
        @NotNull @Min(20) @Max(600) Integer layoutWidth,
        @NotNull @Min(20) @Max(600) Integer layoutDepth,
        @NotNull @Min(6) @Max(300) Integer objectHeight,
        /** Send together on configured tables. Omit for legacy decoration. */
        @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String tableKey,
        String sectionKey,
        @Min(1) @Max(500) Integer guestCapacity,
        @Pattern(regexp = "WHOLE_TABLE|INDIVIDUAL_SEATS") String sellingMode,
        @Pattern(regexp = "PER_TABLE|PER_SEAT") String ticketMode
) {
    public LayoutObjectItem(Long id, LayoutObjectType objectType, TableShape shape, String label,
                            Integer layoutX, Integer layoutY, Integer layoutZ, Integer rotationDegrees,
                            Integer layoutWidth, Integer layoutDepth, Integer objectHeight) {
        this(id, objectType, shape, label, layoutX, layoutY, layoutZ, rotationDegrees, layoutWidth,
                layoutDepth, objectHeight, null, null, null, null, null);
    }
}
