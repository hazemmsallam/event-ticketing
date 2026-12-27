package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * One seat in a full-hall reconcile ({@code PUT /api/halls/{id}/seats}).
 *
 * <p>{@code id == null} means create a new seat; a non-null id updates that existing seat.
 * Any existing seat whose id is absent from the request is deleted (unless it has bookings).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SeatEditItem(
        Long id,
        @NotBlank @Size(max = 16) String label,
        @NotBlank @Size(max = 8) String rowLabel,
        @NotNull @Min(1) Integer rowIndex,
        @NotNull @Min(1) Integer seatNumber,
        @NotNull @Min(0) Integer layoutX,
        @NotNull @Min(0) Integer layoutY,
        @NotNull @Min(-180) @Max(180) Integer rotationDegrees,
        @NotNull @Min(4) @Max(120) Integer layoutWidth,
        @NotNull @Min(4) @Max(120) Integer layoutHeight,
        String sectionName,
        String sectionKey,
        /** Omit both to keep a saved override. Send 0/0 to return to automatic grouping. */
        @Min(0) @Max(5000) Integer assignmentBlock,
        @Min(0) @Max(5000) Integer assignmentPosition,
        /** Omission keeps existing membership. An empty key detaches the chair. */
        @Pattern(regexp = "[A-Za-z0-9_-]{0,64}") String tableKey,
        /** Omission retains a saved stand. Empty string explicitly detaches the seat. */
        @Pattern(regexp = "[A-Za-z0-9:_-]{0,64}") String standKey
) {
    public SeatEditItem(Long id, String label, String rowLabel, Integer rowIndex, Integer seatNumber,
                        Integer layoutX, Integer layoutY, Integer rotationDegrees, Integer layoutWidth,
                        Integer layoutHeight, String sectionName, String sectionKey,
                        Integer assignmentBlock, Integer assignmentPosition, String tableKey) {
        this(id, label, rowLabel, rowIndex, seatNumber, layoutX, layoutY, rotationDegrees,
                layoutWidth, layoutHeight, sectionName, sectionKey, assignmentBlock, assignmentPosition, tableKey, null);
    }

    public SeatEditItem(Long id, String label, String rowLabel, Integer rowIndex, Integer seatNumber,
                        Integer layoutX, Integer layoutY, Integer rotationDegrees, Integer layoutWidth,
                        Integer layoutHeight, String sectionName, String sectionKey,
                        Integer assignmentBlock, Integer assignmentPosition) {
        this(id, label, rowLabel, rowIndex, seatNumber, layoutX, layoutY, rotationDegrees,
                layoutWidth, layoutHeight, sectionName, sectionKey, assignmentBlock, assignmentPosition, null);
    }

    public static boolean validAssignment(Integer block, Integer position) {
        if (block == null || position == null) return block == null && position == null;
        if (block == 0 || position == 0) return block == 0 && position == 0;
        return block >= 1 && block <= 5000 && position >= 1 && position <= 5000;
    }

    public SeatEditItem(Long id, String label, String rowLabel, Integer rowIndex, Integer seatNumber,
                        Integer layoutX, Integer layoutY, Integer rotationDegrees, Integer layoutWidth,
                        Integer layoutHeight, String sectionName, String sectionKey) {
        this(id, label, rowLabel, rowIndex, seatNumber, layoutX, layoutY, rotationDegrees,
                layoutWidth, layoutHeight, sectionName, sectionKey, null, null);
    }

    public SeatEditItem(Long id, String label, String rowLabel, Integer rowIndex, Integer seatNumber,
                        Integer layoutX, Integer layoutY, Integer rotationDegrees, Integer layoutWidth,
                        Integer layoutHeight, String sectionName) {
        this(id, label, rowLabel, rowIndex, seatNumber, layoutX, layoutY, rotationDegrees,
                layoutWidth, layoutHeight, sectionName, null);
    }
}
