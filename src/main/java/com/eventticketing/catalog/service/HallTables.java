package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.VenueTable;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.LayoutObjectItem;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.common.exception.BusinessRuleException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Resolves table membership once per full edit, after new sections and chairs have been created. */
final class HallTables {
    private HallTables() {}

    // Compare managed instances, so recreating a chair or table under the same label still counts
    // as a structural change. Moving or rotating an existing object doesn't change its identity.
    record Table(VenueTable object, Section section, String label, String sellingMode, String ticketMode,
                 Integer capacity, Set<Seat> chairs) {}

    /** Resolve editor keys only after all tables, including new ones, have been reconciled. */
    static void assignChairs(HallLayout hall, Map<Seat, SeatEditItem> items) {
        Map<String, VenueTable> tables = new HashMap<>();
        for (VenueTable table : hall.getTables()) {
            if (table.getTableKey() != null && tables.putIfAbsent(table.getTableKey(), table) != null) {
                throw new BusinessRuleException("Two tables cannot share the same key.");
            }
        }
        items.forEach((seat, item) -> {
            String key = item.tableKey();
            if (key == null) return; // Keep the existing membership on a geometry-only edit.
            if (key.isEmpty()) {
                seat.setTable(null);
                return;
            }
            VenueTable table = tables.get(key);
            if (table == null) {
                throw new BusinessRuleException("Every chair with a table key must reference a table in this hall.");
            }
            seat.setTable(table);
        });
    }

    static Map<String, Table> snapshot(HallLayout hall) {
        Map<String, Table> result = new HashMap<>();
        for (VenueTable obj : hall.getTables()) {
            String key = obj.getTableKey();
            if (key == null) continue;
            Table table = new Table(obj, obj.getSection(), obj.getLabel(), obj.getSellingMode(),
                    obj.getTicketMode(), obj.getGuestCapacity(), new HashSet<>());
            if (result.putIfAbsent(key, table) != null) {
                throw new BusinessRuleException("Two tables cannot share the same key.");
            }
        }
        for (Seat seat : hall.getSeats()) {
            VenueTable linked = seat.getTable();
            if (linked == null) continue;
            Table table = result.get(linked.getTableKey());
            if (table == null || (linked != table.object() && (linked.getId() == null
                    || !linked.getId().equals(table.object().getId())))) {
                throw new BusinessRuleException("Detach the chairs before removing their table.");
            }
            table.chairs().add(seat);
        }
        return result;
    }

    /** Null metadata on a legacy edit preserves an existing table's configuration. */
    static void configure(VenueTable obj, LayoutObjectItem item, Map<String, Section> sections) {
        if (item.tableKey() == null) {
            if (item.sellingMode() != null || item.ticketMode() != null
                    || item.sectionKey() != null || item.guestCapacity() != null) {
                throw new BusinessRuleException("A configured table requires a table key.");
            }
            return;
        }
        if (!item.tableKey().matches("[A-Za-z0-9_-]{1,64}")
                || obj.getTableKey() != null && !item.tableKey().equals(obj.getTableKey())) {
            throw new BusinessRuleException("A table key must be valid and cannot be changed.");
        }
        Section section = item.sectionKey() == null ? null : sections.get(item.sectionKey());
        if (section == null || section.getBookingMode() != SectionBookingMode.SEATED) {
            throw new BusinessRuleException("A table must reference a seated section in this hall.");
        }
        obj.setSection(section);
        obj.setTableKey(item.tableKey());
        obj.setSellingMode(item.sellingMode());
        obj.setTicketMode(item.ticketMode());
        obj.setGuestCapacity(item.guestCapacity());
    }

    static boolean explicitChairlessTable(List<LayoutObjectItem> items, Map<String, Table> before) {
        if (items == null) return false;
        for (var item : items) {
            if (item.tableKey() == null || item.guestCapacity() == null
                    || !"WHOLE_TABLE".equals(item.sellingMode()) || !"PER_TABLE".equals(item.ticketMode())) continue;
            Table old = before.get(item.tableKey());
            if (old == null || !old.chairs().isEmpty()) return true;
        }
        return false;
    }

    /** Only a chairless table adds places beyond the real seat count. */
    static long validate(HallLayout hall, Map<String, Table> before, List<LayoutObjectItem> items) {
        Map<String, Table> tables = snapshot(hall);
        Set<String> explicit = new HashSet<>();
        if (items != null) {
            for (var item : items) if (item.tableKey() != null) explicit.add(item.tableKey());
        }
        Map<Section, Set<String>> labels = new HashMap<>();
        long extra = 0;
        for (var entry : tables.entrySet()) {
            Table table = entry.getValue();
            VenueTable obj = table.object();
            Table old = before.get(entry.getKey());
            if (old != null && obj != old.object()) {
                throw new BusinessRuleException("Save the existing table ID when keeping a table key.");
            }
            if (table.section() == null || !hall.getSections().contains(table.section())
                    || table.section().getBookingMode() != SectionBookingMode.SEATED) {
                throw new BusinessRuleException("A configured table requires a seated section in this hall.");
            }
            if (table.label() == null || !labels.computeIfAbsent(table.section(),
                    k -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)).add(table.label())) {
                throw new BusinessRuleException("Each configured table needs a unique label within its section.");
            }
            if (!SectionGeometry.contains(table.section().getPoints(), obj.getLayoutX() + obj.getLayoutWidth() / 2.0,
                    obj.getLayoutY() + obj.getLayoutDepth() / 2.0)) {
                throw new BusinessRuleException("Table " + table.label() + " must be inside its section.");
            }
            if (table.chairs().stream().anyMatch(s -> s.getSection() != table.section())) {
                throw new BusinessRuleException("Each chair must belong to the same section as its table.");
            }
            if (!("WHOLE_TABLE".equals(table.sellingMode()) || "INDIVIDUAL_SEATS".equals(table.sellingMode()))
                    || !("PER_TABLE".equals(table.ticketMode()) || "PER_SEAT".equals(table.ticketMode()))
                    || "INDIVIDUAL_SEATS".equals(table.sellingMode()) && !"PER_SEAT".equals(table.ticketMode())) {
                throw new BusinessRuleException("Choose a valid selling mode and issue one ticket per individual seat.");
            }
            if (table.chairs().isEmpty()) {
                if (!"WHOLE_TABLE".equals(table.sellingMode()) || !"PER_TABLE".equals(table.ticketMode())
                        || table.capacity() == null || table.capacity() < 1 || table.capacity() > 500
                        || old != null && !old.chairs().isEmpty() && !explicit.contains(entry.getKey())) {
                    throw new BusinessRuleException("A table without chairs needs a guest capacity (1-500),"
                            + " whole-table sales and one ticket per table.");
                }
                extra += table.capacity();
            } else {
                if (table.chairs().size() > 500) {
                    throw new BusinessRuleException("A table cannot have more than 500 chairs.");
                }
                obj.setGuestCapacity(table.chairs().size());
            }
        }
        return extra;
    }
}
