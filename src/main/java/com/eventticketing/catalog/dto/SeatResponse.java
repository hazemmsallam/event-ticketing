package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.Seat;
import com.fasterxml.jackson.annotation.JsonInclude;

public record SeatResponse(
        Long id,
        String label,
        String rowLabel,
        int rowIndex,
        int seatNumber,
        Integer layoutX,
        Integer layoutY,
        Integer rotationDegrees,
        Integer layoutWidth,
        Integer layoutHeight,
        String sectionName,
        Long sectionId,
        Integer assignmentBlock,
        Integer assignmentPosition,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tableKey,
        @JsonInclude(JsonInclude.Include.NON_NULL) String standKey
) {
    public SeatResponse(Long id, String label, String rowLabel, int rowIndex, int seatNumber,
                        Integer layoutX, Integer layoutY, Integer rotationDegrees, Integer layoutWidth,
                        Integer layoutHeight, String sectionName, Long sectionId,
                        Integer assignmentBlock, Integer assignmentPosition, String tableKey) {
        this(id, label, rowLabel, rowIndex, seatNumber, layoutX, layoutY, rotationDegrees, layoutWidth,
                layoutHeight, sectionName, sectionId, assignmentBlock, assignmentPosition, tableKey, null);
    }

    public SeatResponse(Long id, String label, String rowLabel, int rowIndex, int seatNumber,
                        Integer layoutX, Integer layoutY, Integer rotationDegrees, Integer layoutWidth,
                        Integer layoutHeight, String sectionName, Long sectionId,
                        Integer assignmentBlock, Integer assignmentPosition) {
        this(id, label, rowLabel, rowIndex, seatNumber, layoutX, layoutY, rotationDegrees, layoutWidth,
                layoutHeight, sectionName, sectionId, assignmentBlock, assignmentPosition, null);
    }

    public SeatResponse(Long id, String label, String rowLabel, int rowIndex, int seatNumber,
                        Integer layoutX, Integer layoutY, Integer rotationDegrees, Integer layoutWidth,
                        Integer layoutHeight, String sectionName, Long sectionId) {
        this(id, label, rowLabel, rowIndex, seatNumber, layoutX, layoutY, rotationDegrees,
                layoutWidth, layoutHeight, sectionName, sectionId, null, null);
    }

    public static SeatResponse from(Seat s) {
        var section = s.getSection();
        return new SeatResponse(s.getId(), s.getLabel(), s.getRowLabel(), s.getRowIndex(),
                s.getSeatNumber(), s.getLayoutX(), s.getLayoutY(),
                s.getRotationDegrees(), s.getLayoutWidth(), s.getLayoutHeight(),
                section != null ? section.getName() : s.getDraftSectionName(),
                section != null ? section.getId() : null,
                s.getAssignmentBlock(), s.getAssignmentPosition(), s.getTableKey(), s.getStandKey());
    }
}
