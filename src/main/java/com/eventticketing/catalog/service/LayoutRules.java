package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.SeatLayoutItem;
import com.eventticketing.common.exception.BusinessRuleException;

import java.util.HashSet;
import java.util.Set;

/** Rules shared by position edits and full replacement. No database access. */
final class LayoutRules {
    private LayoutRules() {}

    // Check the final state under the hall lock so positions can be swapped in
    // one edit. Two new sections may share a name and both still have null IDs.
    static void validateAssignmentPositions(HallLayout hall) {
        record Slot(Section section, String standKey, int rowIndex, String rowLabel, int block, int position) {}
        Set<Slot> used = new HashSet<>();
        for (Seat seat : hall.getSeats()) {
            if (seat.getAssignmentBlock() == null || seat.getSection() == null) continue;
            // A physical row spans price zones. Legacy rows remain local to their section.
            var slot = new Slot(seat.getStandKey() == null ? seat.getSection() : null, seat.getStandKey(),
                    seat.getRowIndex(), seat.getRowLabel(),
                    seat.getAssignmentBlock(), seat.getAssignmentPosition());
            if (!used.add(slot)) {
                throw new BusinessRuleException("Duplicate assignment position " + slot.position()
                        + " in block " + slot.block() + " of row " + slot.rowLabel() + " at seat " + seat.getLabel() + ".");
            }
        }
    }

    static void recomputeCapacity(HallLayout hall, long chairlessPlaces) {
        long generalAdmissionCapacity = hall.getSections().stream()
                .filter(section -> section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION)
                .mapToLong(section -> section.getCapacity() == null ? 0 : section.getCapacity()).sum();
        long capacity = hall.getSeats().size() + generalAdmissionCapacity + chairlessPlaces;
        if (capacity > Integer.MAX_VALUE) {
            throw new BusinessRuleException("Combined hall capacity is too large.");
        }
        hall.setCapacity((int) capacity);
    }

    static void validateSeatLayout(SeatLayoutItem item, int canvasWidth, int canvasHeight) {
        validateSeatGeometry(item.layoutX(), item.layoutY(), item.layoutWidth(), item.layoutHeight(),
                item.rotationDegrees(), canvasWidth, canvasHeight);
    }

    static void validateSeatGeometry(int x, int y, int w, int h, int rot, int canvasWidth, int canvasHeight) {
        if (x < 0 || y < 0) {
            throw new BusinessRuleException("Seat layout coordinates cannot be negative.");
        }
        if (x > canvasWidth || y > canvasHeight) {
            throw new BusinessRuleException("Seat layout coordinates must fit inside the hall canvas.");
        }
        if (w < 4 || h < 4) {
            throw new BusinessRuleException("Seat layout dimensions are too small.");
        }
        if (w > 120 || h > 120) {
            throw new BusinessRuleException("Seat layout dimensions are too large.");
        }
        if (rot < -180 || rot > 180) {
            throw new BusinessRuleException("Seat rotation must be between -180 and 180 degrees.");
        }
    }

    static String normalizeSectionName(String sectionName) {
        if (sectionName == null || sectionName.isBlank()) {
            return null;
        }
        String normalized = sectionName.trim();
        if (normalized.length() > 80) {
            throw new BusinessRuleException("Section name must be 80 characters or fewer.");
        }
        return normalized;
    }
}
