package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.LayoutElement;
import com.eventticketing.catalog.domain.LayoutObject;
import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.TableShape;
import com.eventticketing.catalog.domain.VenueTable;
import com.eventticketing.catalog.dto.LayoutObjectItem;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Edits tables and decorations, preserving the separate identity spaces. */
final class LayoutElementEditor {
    private LayoutElementEditor() {}

    // Clients still send one collection. IDs belong to the entity type that issued them.
    private record ElementId(boolean table, Long id) {}

    static void reconcileLayoutObjects(HallLayout hall, List<LayoutObjectItem> items, Map<String, Section> sectionsByKey,
            int canvasWidth, int canvasHeight) {
        Map<ElementId, LayoutElement> existing = new HashMap<>();
        hall.getLayoutObjects().forEach(o -> existing.put(new ElementId(false, o.getId()), o));
        hall.getTables().forEach(t -> existing.put(new ElementId(true, t.getId()), t));

        Set<ElementId> kept = new HashSet<>();
        for (LayoutObjectItem item : items) {
            boolean table = item.objectType() == null || item.objectType() == LayoutObjectType.TABLE;
            ElementId key = new ElementId(table, item.id());
            if (item.id() != null && !existing.containsKey(key)) {
                throw ResourceNotFoundException.of(table ? "VenueTable" : "LayoutObject", item.id());
            }
            if (item.id() != null && !kept.add(key)) {
                throw new BusinessRuleException("Duplicate layout object ID.");
            }
            if (!table && (item.tableKey() != null || item.sectionKey() != null || item.guestCapacity() != null
                    || item.sellingMode() != null || item.ticketMode() != null)) {
                throw new BusinessRuleException("Only tables may specify a section, capacity or selling options.");
            }
            validateLayoutObject(item, canvasWidth, canvasHeight);
        }

        hall.getLayoutObjects().removeIf(obj -> !kept.contains(new ElementId(false, obj.getId())));
        hall.getTables().removeIf(obj -> !kept.contains(new ElementId(true, obj.getId())));

        for (LayoutObjectItem item : items) {
            LayoutElement obj;
            if (item.objectType() == null || item.objectType() == LayoutObjectType.TABLE) {
                VenueTable table = item.id() == null ? new VenueTable() :
                        (VenueTable) existing.get(new ElementId(true, item.id()));
                HallTables.configure(table, item, sectionsByKey);
                if (item.tableKey() == null) {
                    // A drawing has no booking key, but still occupies one physical section.
                    var owners = hall.getSections().stream()
                            .filter(z -> z.getBookingMode() == SectionBookingMode.SEATED)
                            .filter(z -> SectionGeometry.contains(z.getPoints(), item.layoutX() + item.layoutWidth()/2d,
                                    item.layoutY() + item.layoutDepth()/2d)).toList();
                    if (owners.size() != 1) throw new BusinessRuleException("Draw the table inside one seated section.");
                    table.setSection(owners.getFirst());
                }
                if (item.id() == null) {
                    hall.addTable(table);
                }
                obj = table;
            } else {
                LayoutObject decoration = item.id() == null ? new LayoutObject() :
                        (LayoutObject) existing.get(new ElementId(false, item.id()));
                if (item.id() == null) hall.addLayoutObject(decoration);
                decoration.setObjectType(item.objectType());
                obj = decoration;
            }
            obj.setLabel(normalizeLabel(item.label()));
            obj.setLayoutX(item.layoutX());
            obj.setLayoutY(item.layoutY());
            obj.setLayoutZ(item.layoutZ());
            obj.setShape(item.shape());
            obj.setRotationDegrees(item.rotationDegrees());
            obj.setLayoutWidth(item.layoutWidth());
            obj.setLayoutDepth(item.layoutDepth());
            obj.setObjectHeight(item.objectHeight());
        }
    }

    private static void validateLayoutObject(LayoutObjectItem item, int canvasWidth, int canvasHeight) {
        LayoutObjectType type = item.objectType() != null ? item.objectType() : LayoutObjectType.TABLE;
        if (item.shape() == null) {
            throw new BusinessRuleException("A layout object requires a shape.");
        }
        if (type != LayoutObjectType.TABLE && item.shape() != TableShape.RECTANGLE) {
            throw new BusinessRuleException("Screens, entrances and gates must use a rectangular footprint.");
        }
        if (item.layoutX() < 0 || item.layoutY() < 0) {
            throw new BusinessRuleException("Layout object coordinates cannot be negative.");
        }
        if (item.layoutX() > canvasWidth || item.layoutY() > canvasHeight) {
            throw new BusinessRuleException("Layout object must fit inside the hall canvas.");
        }
        if (item.shape() == TableShape.CIRCLE && !item.layoutWidth().equals(item.layoutDepth())) {
            throw new BusinessRuleException("A circular table's width and diameter must match.");
        }
        if (item.shape() == TableShape.SQUARE && !item.layoutWidth().equals(item.layoutDepth())) {
            throw new BusinessRuleException("A square table's width and length must match.");
        }
    }

    private static String normalizeLabel(String label) {
        if (label == null || label.isBlank()) {
            return null;
        }
        String normalized = label.trim();
        if (normalized.length() > 80) {
            throw new BusinessRuleException("Label must be 80 characters or fewer.");
        }
        return normalized;
    }
}
