package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.*;
import com.eventticketing.common.exception.BusinessRuleException;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/** One save attempt, including a fresh occupancy check when the admin confirms. */
final class TableEditGuard {
    private final List<Event> events;
    private final Set<Long> occupiedSeats;
    private final Set<Long> occupiedTables;
    private final Set<Long> importedSeats;
    private final Set<Long> importedTables;
    private final Set<Long> overridden = new HashSet<>();
    private final LayoutSales policy;
    private final Map<VenueTable, Drawing> drawings;

    // Read once under the event/layout locks. No query may auto-flush an edited graph later.
    static TableEditGuard snapshot(HallLayout hall, List<Event> events, Set<Long> importedSeats,
                                   LayoutSales sales, Instant now) {
        var use = sales.tableUse(events.stream().map(Event::getId).toList(), now);
        return new TableEditGuard(hall, events, importedSeats, sales,
                use.occupiedTables(), use.occupiedSeats(), use.importedTables());
    }

    private TableEditGuard(HallLayout hall, List<Event> events, Set<Long> importedSeats, LayoutSales policy,
                           Set<Long> occupiedTables, Set<Long> occupiedSeats, Set<Long> importedTables) {
        this.events = events;
        this.policy = policy;
        this.importedSeats = importedSeats;
        this.occupiedTables = occupiedTables;
        this.occupiedSeats = occupiedSeats;
        this.importedTables = importedTables;
        drawings = drawingsOf(hall);
        for (var event : events) {
            for (var override : event.getTableOverrides()) overridden.add(override.getTableId());
        }
    }

    void check(HallLayout hall, Map<String, HallTables.Table> before, boolean confirmed) {
        var after = HallTables.snapshot(hall);
        var changed = new LinkedHashSet<VenueTable>();
        var keys = new TreeSet<>(before.keySet());
        keys.addAll(after.keySet());
        for (String key : keys) {
            var prior = before.get(key);
            var next = after.get(key);
            if (Objects.equals(prior, next)) continue;
            // Check both ends of a transfer, including a previously standalone chair.
            if (prior != null) checkFree(prior);
            if (next != null) checkFree(next);
            var table = next == null ? prior : next;
            checkReferences(table);
            if (next != null) checkOffer(next);
            changed.add(table.object());
        }

        // Old table drawings have no sales key. Warn about visual changes too, but
        // never guess their seat membership from proximity or a matching label.
        var current = drawingsOf(hall);
        drawings.forEach((object, drawing) -> {
            if (!drawing.equals(current.get(object))) {
                var linked = before.get(object.getTableKey());
                if (linked != null) checkFree(linked);
                changed.add(object);
            }
        });
        current.keySet().stream().filter(o -> !drawings.containsKey(o)).forEach(changed::add);
        if (changed.isEmpty() || confirmed) return;
        var names = events.stream().map(e -> Objects.toString(e.getName(), "Event") + " (#" + e.getId() + ")").toList();
        var labels = changed.stream().map(o -> (o.getSection() == null ? "" : o.getSection().getName() + " / ")
                + Objects.toString(o.getLabel(), "Unlabelled table")).toList();
        throw new BusinessRuleException("TABLE_CHANGE_CONFIRMATION_REQUIRED", "Confirm table changes: " + summary(labels)
                + ". This layout is in use by " + summary(names)
                + ". Saving changes the live map and may change availability, prices and ticket issuance."
                + " A whole table uses the section price once, not once per chair."
                + (events.stream().anyMatch(Event::isExternalSeatTickets)
                    ? " Places without matching imported tickets cannot be sold." : "")
                + " Review the changes before saving or clone the layout to keep events unchanged.");
    }

    void checkRemoval(HallTables.Table table) {
        checkFree(table);
        checkReferences(table);
    }

    private void checkReferences(HallTables.Table table) {
        var id = table.object().getId();
        if (id != null && overridden.contains(id)) {
            throw new BusinessRuleException("Table " + table.label() + " is in use by a custom event offer."
                    + " Keep its settings or clone this layout.");
        }
        if (id != null && importedTables.contains(id)) {
            throw new BusinessRuleException("Table " + table.label() + " has an imported table pass."
                    + " Keep its configuration or clone this layout.");
        }
    }

    private void checkFree(HallTables.Table table) {
        var id = table.object().getId();
        if ((id != null && occupiedTables.contains(id)) || hasSeat(table, occupiedSeats)) {
            throw new BusinessRuleException("Table " + table.label() + " or one of its chairs is booked or on hold."
                    + " Keep it unchanged or clone this layout.");
        }
    }

    private void checkOffer(HallTables.Table table) {
        if ("PER_TABLE".equals(table.ticketMode()) && hasSeat(table, importedSeats)) {
            throw new BusinessRuleException("Table " + table.label() + " has imported seat tickets."
                    + " Choose one ticket per seat or clone this layout for a single table pass.");
        }
        for (Event event : events) {
            if (event.getStatus() != EventStatus.PUBLISHED && event.getStatus() != EventStatus.SOLD_OUT) continue;
            if ("WHOLE_TABLE".equals(table.sellingMode()) && table.capacity() > policy.limitFor(event)) {
                throw new BusinessRuleException("Table " + table.label() + " exceeds the booking limit of "
                        + policy.limitFor(event) + " guests for " + event.getName() + ".");
            }
            if (event.getPricing().stream().noneMatch(p -> p.getSection().getId().equals(table.section().getId()))) {
                throw new BusinessRuleException("The section for table " + table.label()
                        + " has no price for " + event.getName() + ". Use a priced section or clone the layout.");
            }
        }
    }

    private static boolean hasSeat(HallTables.Table table, Set<Long> ids) {
        return table.chairs().stream().map(Seat::getId).filter(Objects::nonNull).anyMatch(ids::contains);
    }

    private static String summary(List<String> names) {
        return names.stream().limit(5).collect(Collectors.joining(", "))
                + (names.size() > 5 ? " and " + (names.size() - 5) + " more" : "");
    }

    private record Drawing(String label, TableShape shape, Integer x, Integer y, Integer z,
                           Integer rotation, Integer width, Integer depth, Integer height) {}

    private static Map<VenueTable, Drawing> drawingsOf(HallLayout hall) {
        var result = new LinkedHashMap<VenueTable, Drawing>();
        for (var o : hall.getTables()) {
            result.put(o, new Drawing(o.getLabel(), o.getShape(), o.getLayoutX(), o.getLayoutY(), o.getLayoutZ(),
                    o.getRotationDegrees(), o.getLayoutWidth(), o.getLayoutDepth(), o.getObjectHeight()));
        }
        return result;
    }
}
