package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Two-phase seat edits keep FK releases between validation and managed inserts. */
@lombok.RequiredArgsConstructor
final class SeatEditor {
    private final LayoutUsageGuard guard;
    private final EntityManager entityManager;

    record Changes(Map<Long, Seat> existing, Set<String> labels) {}

    Changes prepare(HallLayout hall, UpdateHallSeatsRequest request, Set<Long> assigned) {
        Map<Long, Seat> existingById = hall.getSeats().stream()
                .collect(Collectors.toMap(Seat::getId, Function.identity()));

        // Check every identity before releasing any labels for a swap.
        Set<String> labels = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<Long> keptIds = new HashSet<>();
        List<Long> renumbered = new ArrayList<>();
        for (SeatEditItem item : request.seats()) {
            String label = item.label().trim();
            if (!labels.add(label)) {
                throw new BusinessRuleException("Duplicate seat label: " + label + ".");
            }
            if (!SeatEditItem.validAssignment(item.assignmentBlock(), item.assignmentPosition())) {
                throw new BusinessRuleException("Seat " + label
                        + " requires a block and position from 1 to 5000, or 0 for both to reset.");
            }
            if (item.id() != null) {
                Seat old = existingById.get(item.id());
                if (old == null) throw ResourceNotFoundException.of("Seat", item.id());
                if (!keptIds.add(item.id())) throw new BusinessRuleException("Duplicate seat ID.");
                if (!old.getLabel().equals(label) || !old.getRowLabel().equals(item.rowLabel().trim())
                        || old.getRowIndex() != item.rowIndex() || old.getSeatNumber() != item.seatNumber()) {
                    if (assigned.contains(item.id())) {
                        throw new BusinessRuleException("Cannot rename or renumber seat " + old.getLabel()
                                + " with an imported ticket.");
                    }
                    renumbered.add(item.id());
                }
            }
            LayoutRules.validateSeatGeometry(item.layoutX(), item.layoutY(), item.layoutWidth(), item.layoutHeight(),
                    item.rotationDegrees(), request.layoutWidth(), request.layoutHeight());
        }
        guard.rejectBookedSeats(renumbered, existingById, "rename or renumber");

        // Delete existing seats not referenced by the request (blocked if they have
        // bookings).
        Set<Long> toDelete = existingById.keySet().stream().filter(existingId -> !keptIds.contains(existingId))
                .collect(Collectors.toSet());
        if (!toDelete.isEmpty()) {
            if (toDelete.stream().anyMatch(assigned::contains)) {
                throw new BusinessRuleException("Cannot delete seats with imported tickets.");
            }
            guard.rejectBookedSeats(List.copyOf(toDelete), existingById, "delete");
            hall.getSeats().removeIf(seat -> toDelete.contains(seat.getId()));
            // Flush the deletes so freed labels can be reused by inserts below (unique
            // index).
            entityManager.flush();
        }

        return new Changes(existingById, labels);
    }

    Map<Seat, SeatEditItem> apply(HallLayout hall, UpdateHallSeatsRequest request, Changes changes) {
        var existingById = changes.existing();
        var labels = changes.labels();
        // Reversing a numbered row can exchange labels between two saved seats.
        // Free reused labels first, without changing seat IDs or ticket links.
        releaseReusedSeatLabels(request.seats(), existingById, labels);

        // Apply updates and creates.
        Map<Seat, SeatEditItem> seatItems = new LinkedHashMap<>();
        for (SeatEditItem item : request.seats()) {
            Seat seat;
            if (item.id() != null) {
                seat = existingById.get(item.id());
            } else {
                seat = new Seat();
                hall.addSeat(seat);
            }
            seat.setLabel(item.label().trim());
            seat.setRowLabel(item.rowLabel().trim());
            seat.setRowIndex(item.rowIndex());
            seat.setSeatNumber(item.seatNumber());
            if (item.assignmentBlock() != null) {
                boolean reset = item.assignmentBlock() == 0;
                seat.setAssignmentBlock(reset ? null : item.assignmentBlock());
                seat.setAssignmentPosition(reset ? null : item.assignmentPosition());
            }
            seat.setLayoutX(item.layoutX());
            seat.setLayoutY(item.layoutY());
            seat.setRotationDegrees(item.rotationDegrees());
            seat.setLayoutWidth(item.layoutWidth());
            seat.setLayoutHeight(item.layoutHeight());
            seatItems.put(seat, item);
        }

        return seatItems;
    }

    private void releaseReusedSeatLabels(List<SeatEditItem> items, Map<Long, Seat> existing, Set<String> requested) {
        if (existing.isEmpty()) return;
        Set<String> reserved = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        reserved.addAll(requested);
        List<Seat> moving = new ArrayList<>();
        for (SeatEditItem item : items) {
            Seat seat = item.id() == null ? null : existing.get(item.id());
            if (seat != null && !item.label().trim().equalsIgnoreCase(seat.getLabel())
                    && reserved.contains(seat.getLabel())) {
                moving.add(seat);
            }
        }
        if (moving.isEmpty()) return;
        existing.values().forEach(seat -> reserved.add(seat.getLabel()));
        int n = 0;
        for (Seat seat : moving) {
            String temporary;
            do {
                temporary = "~" + ++n;
            } while (!reserved.add(temporary));
            seat.setLabel(temporary);
        }
        // MySQL checks uq_seat_hall_label per statement. This flush stays
        // inside the same locked transaction as the final names.
        entityManager.flush();
    }
}
