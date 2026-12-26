package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.dto.LayoutObjectItem;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.common.exception.BusinessRuleException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.*;

/** A single V2 draft section. No saved IDs, events, reservations or ticket inventory are accessed. */
public final class AssignmentPreview {
    private AssignmentPreview() {}

    public record Request(@NotEmpty @Size(max=5000) List<@NotNull @Valid SeatEditItem> seats,
                          @NotNull @Size(max=1000) List<@NotNull @Valid LayoutObjectItem> layoutObjects,
                          @NotNull @Min(1) @Max(5000) Integer quantity,
                          @NotNull @Size(max=5000) List<@NotBlank String> unavailableLabels) {}
    public record Place(String label, int block, int position, boolean table) {}
    public record Result(List<String> selected, List<Place> places, String strategy) {}

    public static Result preview(Request request) {
        var labels = new HashSet<String>();
        var seats = new ArrayList<Seat>();
        var draftSurfaces = new HashMap<Seat, String>();
        var draftTables = new HashMap<Seat, String>();
        String key = request.seats().getFirst().sectionKey();
        for (var item : request.seats()) {
            if (!Objects.equals(key,item.sectionKey()) || !labels.add(item.label()))
                throw new BusinessRuleException("Preview one section with distinct seat labels.");
            if (!SeatEditItem.validAssignment(item.assignmentBlock(),item.assignmentPosition()))
                throw new BusinessRuleException("Provide a valid block and position together.");
            var seat = new Seat();
            seat.setLabel(item.label());
            seat.setRowLabel(item.rowLabel());
            seat.setRowIndex(item.rowIndex());
            seat.setSeatNumber(item.seatNumber());
            if (item.standKey() != null && !item.standKey().isEmpty()) draftSurfaces.put(seat, item.standKey());
            if (item.tableKey() != null && !item.tableKey().isEmpty()) draftTables.put(seat, item.tableKey());
            seat.setLayoutX(item.layoutX());
            seat.setLayoutY(item.layoutY());
            seat.setLayoutWidth(item.layoutWidth());
            seat.setLayoutHeight(item.layoutHeight());
            if (item.assignmentBlock()!=null && item.assignmentBlock()>0) {
                seat.setAssignmentBlock(item.assignmentBlock());
                seat.setAssignmentPosition(item.assignmentPosition());
            }
            seats.add(seat);
        }
        var unavailable = new HashSet<>(request.unavailableLabels());
        // The hall editor previews its own defaults. An event can override them later.
        Set<String> bundled = new HashSet<>();
        var tables = new ArrayList<SeatOrder.Table>();
        for (var table : request.layoutObjects()) {
            if (table.objectType() != null && table.objectType() != LayoutObjectType.TABLE) continue;
            if (table.tableKey() != null && "WHOLE_TABLE".equals(table.sellingMode())) bundled.add(table.tableKey());
            if (table.label() != null) {
                tables.add(SeatOrder.Table.fromFootprint(table.label(), table.tableKey(), table.layoutX(),
                        table.layoutY(), table.layoutWidth(), table.layoutDepth()));
            }
        }
        for (var seat : seats) if (bundled.contains(draftTables.get(seat))) unavailable.add(seat.getLabel());
        if (!labels.containsAll(unavailable) || request.quantity()>labels.size()-unavailable.size())
            throw new BusinessRuleException("Choose a quantity within the simulated available seats.");

        var blocks = SeatOrder.blocks(seats, tables, draftSurfaces::get, draftTables::get);
        var pick = SeatAllocator.choose(blocks,s -> !unavailable.contains(s.getLabel()),request.quantity());
        var places = new ArrayList<Place>();
        for (var block : blocks) {
            int next = 1;
            for (var seat : block.seats()) {
                places.add(new Place(seat.getLabel(),block.number(),
                        seat.getAssignmentPosition()==null ? next++ : seat.getAssignmentPosition(),block.table()));
            }
        }
        return new Result(pick.seats().stream().map(Seat::getLabel).toList(),places,pick.strategy());
    }
}
