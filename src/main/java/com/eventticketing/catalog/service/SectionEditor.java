package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.LayoutSurface;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.SectionItem;
import com.eventticketing.catalog.dto.ShapeBox;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.catalog.repository.EventPricingRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reconciles section, surface and seat identities. Runs within the caller’s layout transaction. */
@lombok.RequiredArgsConstructor
final class SectionEditor {
    private final LayoutSales sales;
    private final EventPricingRepository eventPricingRepository;
    private final EntityManager entityManager;

    /** Match editor keys against the new layout, including surfaces created in this save. */
    void reconcileSurfaces(HallLayout hall, List<StandItem> stands, Map<Seat, SeatEditItem> seatItems) {
        if (stands != null) {
            // A layout-only resize can omit the section list. Full-stand boundaries
            // follow the new footprint, while a custom divider must still be valid.
            for (Section section : hall.getSections()) {
                if (section.surfaceKey() != null && section.getBookingMode() == SectionBookingMode.SEATED
                        && section.getPoints().equals(section.getSurface().getPoints())) {
                    section.setPoints(new ArrayList<>());
                }
            }
            hall.setStands(stands);
        }
        var surfaces = hall.getSurfaces().stream().collect(Collectors.toMap(LayoutSurface::getKey, Function.identity()));
        seatItems.forEach((seat, item) -> {
            String key = item.standKey();
            if (key == null) return; // Older clients omit the key to retain the current surface.
            LayoutSurface surface = key.isEmpty() ? null : surfaces.get(key);
            if (!key.isEmpty() && (surface == null || LayoutSurface.FLOOR.equals(key))) {
                throw new BusinessRuleException("Unknown stand for seat " + seat.getLabel() + ".");
            }
        });
    }

    private static Set<Long> keptSectionIds(List<SectionItem> items) {
        return items.stream().map(SectionItem::id).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    /**
     * Everything that references a section must be resolved before it can be deleted, or the
     * FKs (seat.section_id, event_pricing.section_id, booking_ga_line.section_id) reject the delete.
     */
    void releaseRemovedSections(HallLayout hall, List<SectionItem> items, List<Event> affected) {
        Set<Long> keptIds = keptSectionIds(items);
        List<Long> removedIds = hall.getSections().stream().map(Section::getId).filter(id -> !keptIds.contains(id))
                .toList();
        if (removedIds.isEmpty()) return;
        // A section with general-admission bookings represents real sales: refuse to delete it,
        // mirroring how seats with bookings are protected.
        List<Long> soldIds = sales.bookedSections(removedIds);
        if (!soldIds.isEmpty()) {
            String names = hall.getSections().stream().filter(s -> soldIds.contains(s.getId()))
                    .map(Section::getName).collect(Collectors.joining(", "));
            throw new BusinessRuleException("Cannot delete sections that have bookings: " + names + ".");
        }
        // Keep managed event aggregates consistent with their orphan-removing collections.
        for (Event event : affected) {
            event.getPricing().removeIf(price -> removedIds.contains(price.getSection().getId()));
        }
        eventPricingRepository.deleteBySectionIdIn(removedIds);
        entityManager.flush();
    }

    /** Release section FKs after seats, prices and tables, before Hibernate removes the parent surfaces. */
    void removeSurfaceSections(HallLayout hall, Set<String> removedSurfaces) {
        if (removedSurfaces.isEmpty()) return;
        if (hall.getTables().stream().anyMatch(table -> table.getSurface() != null
                && removedSurfaces.contains(table.getSurface().getKey()))) {
            throw new BusinessRuleException(LayoutUsageGuard.SURFACE_DELETE_MISMATCH);
        }
        if (hall.getSections().removeIf(section -> removedSurfaces.contains(section.surfaceKey()))) {
            entityManager.flush();
        }
    }

    /** Reconcile the full section list, detaching seats from removed sections before the flush. */
    Map<String, Section> reconcileSections(HallLayout hall, List<SectionItem> items, List<StandItem> stands,
            Map<Seat, SeatEditItem> seatItems) {
        Map<String, Section> sectionsByKey = new HashMap<>();
        Map<Long, Section> existingById = hall.getSections().stream()
                .collect(Collectors.toMap(Section::getId, Function.identity()));

        Set<Long> keptIds = keptSectionIds(items);
        hall.getSections().removeIf(s -> !keptIds.contains(s.getId()));
        reconcileSurfaces(hall, stands, seatItems);

        for (SectionItem item : items) {
            Section section;
            if (item.id() != null) {
                section = existingById.get(item.id());
            } else {
                section = new Section();
            }
            if (item.bookingMode() == SectionBookingMode.EMPTY && item.id() != null && section.sellable()) {
                throw new BusinessRuleException("Remove the existing sales section before creating a new empty area.");
            }
            section.setName(item.name().trim());
            section.setBookingMode(item.bookingMode());
            section.setCapacity(item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION ? item.capacity() : null);
            section.setShapeKind(item.shapeKind());
            section.setColor(item.color());
            var previousSurface = section.getSurface();
            if (item.additionalSurfaceKeys() != null && !item.additionalSurfaceKeys().isEmpty()) {
                throw new BusinessRuleException("Create a separate section on each surface.");
            }
            if (item.surfaceKey() != null && !item.surfaceKey().isBlank()) {
                section.setSurface(hall.surface(item.surfaceKey()));
            } else if (item.surfaceKey() == null && item.clientKey() != null &&
                    seatItems.values().stream().anyMatch(c -> item.clientKey().equals(c.sectionKey()) && c.standKey() != null && !c.standKey().isBlank())) {
                var keys = seatItems.values().stream().filter(c -> item.clientKey().equals(c.sectionKey()))
                        .map(SeatEditItem::standKey).filter(k -> k != null && !k.isBlank()).distinct().toList();
                if (keys.size() != 1) throw new BusinessRuleException("Create a separate section on each surface.");
                section.setSurface(hall.surface(keys.getFirst()));
            } else if (section.getSurface() == null && HallStands.raised(item.tiering())) {
                // Legacy requests with an explicit tier profile define their own physical stand.
                // promoteLegacy binds it after resolving seats and tables.
            } else if (section.getSurface() == null || item.surfaceKey() != null && section.surfaceKey() != null) {
                throw new BusinessRuleException("Choose one surface for section " + section.getName() + ".");
            }
            if (item.id() == null) hall.addSection(section);
            boolean admission = section.surfaceKey() != null && item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION;
            section.setTiering(admission ? null :
                    TieredSeating.reconcile(item.bookingMode(), section.getTiering(), item.tiering()));
            if (item.serviceFeePerTicket() != null) {
                section.setServiceFeePerTicket(item.serviceFeePerTicket());
            }
            // A client which omits geometry should not erase a drawn boundary.
            // An explicit [] with a surface key requests an automatic outline.
            boolean keepBoundary = previousSurface == section.getSurface() && section.surfaceKey() != null && item.bookingMode() == SectionBookingMode.SEATED
                    && item.shapeBox() == null && (item.points() == null
                    || item.points().isEmpty() && item.surfaceKey() == null);
            if (!keepBoundary) section.setPoints(new ArrayList<>(resolveSectionPoints(item)));
            if (item.clientKey() != null && (item.clientKey().isBlank()
                    || sectionsByKey.putIfAbsent(item.clientKey(), section) != null)) {
                throw new BusinessRuleException("Section keys must be nonblank and unique.");
            }
        }
        // Independent surfaces own their footprints. HallStands checks their boundaries
        // against floor sections and validates individual sales zones inside them.
        var sections = hall.getSections().stream().filter(s -> s.surfaceKey() == null).toList();
        var areas = sections.stream().map(section -> SectionGeometry.sectionArea(section.getPoints())).toList();
        for (int i = 0; i < areas.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (!areas.get(i).getBounds2D().intersects(areas.get(j).getBounds2D())) {
                    continue;
                }
                var intersection = (java.awt.geom.Area) areas.get(i).clone();
                intersection.intersect(areas.get(j));
                if (!intersection.isEmpty()) {
                    throw new BusinessRuleException("Sections " + sections.get(j).getName()
                            + " and " + sections.get(i).getName() + " overlap.");
                }
            }
        }
        return sectionsByKey;
    }

    /**
     * Resolves a section's boundary points: explicit {@code points} always win;
     * otherwise, when a {@code shapeKind} preset and a {@code shapeBox} are
     * supplied, the polygon is generated from them (see {@link ShapePoints}). Falls
     * back to an empty boundary when neither is given.
     */
    private List<PointItem> resolveSectionPoints(SectionItem item) {
        if (item.points() != null && !item.points().isEmpty()) {
            return item.points();
        }
        ShapeBox box = item.shapeBox();
        if (item.shapeKind() != null && box != null) {
            double rotation = box.rotationDegrees() != null ? box.rotationDegrees() : 0.0;
            return ShapePoints.forShape(item.shapeKind(), box.x(), box.y(), box.width(), box.height(), rotation);
        }
        return List.of();
    }

    /**
     * Resolves explicit seat assignments. Requests without keys retain the legacy
     * polygon-based assignment.
     */
    void assignSeatsToSections(HallLayout hall, Map<Seat, SeatEditItem> seatItems,
            Map<String, Section> sectionsByKey) {
        List<Section> seated = hall.getSections().stream().filter(s -> s.getBookingMode() == SectionBookingMode.SEATED)
                .toList();
        // A single automatic zone covers its full stand even before validation
        // materializes its points. Never guess between multiple unbounded fares.
        var standCounts = seated.stream().filter(s -> s.surfaceKey() != null)
                .collect(Collectors.groupingBy(Section::surfaceKey, Collectors.counting()));
        List<List<PointItem>> polygons = seated.stream().map(s ->
                s.surfaceKey() != null && s.getPoints().isEmpty() && standCounts.get(s.surfaceKey()) == 1
                        ? s.getSurface().getPoints() : s.getPoints()).toList();

        for (Seat seat : hall.getSeats()) {
            Integer lx = seat.getLayoutX(), ly = seat.getLayoutY();
            Integer lw = seat.getLayoutWidth(), lh = seat.getLayoutHeight();
            if (lx == null || ly == null || lw == null || lh == null) {
                seat.setSection(null);
                continue;
            }
            double cx = lx + lw / 2.0;
            double cy = ly + lh / 2.0;
            String sectionKey = seatItems.get(seat).sectionKey();
            if (sectionKey != null) {
                Section section = sectionKey.isEmpty() ? null : sectionsByKey.get(sectionKey);
                if (!sectionKey.isEmpty() && (section == null || section.getBookingMode() != SectionBookingMode.SEATED)) {
                    throw new BusinessRuleException("Seat " + seat.getLabel() + " must reference a seated section in this hall.");
                }
                // Stand geometry is checked separately, including seats saved by older editors.
                if (section != null && section.surfaceKey() == null
                        && !SectionGeometry.containsSeat(section.getPoints(), lx, ly, lw, lh, seat.getRotationDegrees())) {
                    throw new BusinessRuleException("Seat " + seat.getLabel() + " is outside section " + section.getName() + ".");
                }
                seat.setSection(section);
                continue;
            }
            // Legacy position-only edits must never move an assigned chair into another fare.
            // A new, unassigned chair may use the boundary drawn on its own surface.
            if (seat.getStandKey() != null && seat.getSection() != null) continue;
            Section match = null;
            double matchArea = Double.POSITIVE_INFINITY;
            for (int i = 0; i < seated.size(); i++) {
                String requested = seatItems.get(seat).standKey();
                String key = requested == null ? seat.getStandKey() : requested.isEmpty() ? null : requested;
                if (!Objects.equals(key, seated.get(i).surfaceKey())) continue;
                if (SectionGeometry.contains(polygons.get(i), cx, cy)) {
                    double area = SectionGeometry.area(polygons.get(i));
                    if (area < matchArea) {
                        match = seated.get(i);
                        matchArea = area;
                    }
                }
            }
            seat.setSection(match);
        }
    }
}
