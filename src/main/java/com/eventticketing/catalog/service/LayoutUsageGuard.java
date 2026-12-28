package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.SectionItem;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.exception.ResourceNotFoundException;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Protects sales, ticket assignments, GA capacities and builder revisions on a layout edit. */
@lombok.RequiredArgsConstructor
final class LayoutUsageGuard {
    static final String SURFACE_DELETE_MISMATCH =
            "Surface deletion does not match the saved layout. Reload and confirm again.";

    private final HallLayoutRepository hallRepository;
    private final LayoutSales sales;
    private final Clock clock;

    void applyHallDesign(HallLayout hall, UpdateHallSeatsRequest request, Set<Long> assigned) {
        var design = request.hallDesign();
        var previous = hall.getHallDesign();
        if (design == null) {
            if (previous != null || "CUSTOM_HALL".equals(request.architectureTemplate())) {
                throw new BusinessRuleException("Reload the layout and save from V2 or Hall Builder 3D.");
            }
            return;
        }
        if (!"CUSTOM_HALL".equals(request.architectureTemplate()) || hall.getHallType() != HallType.REGULAR
                || request.stands() == null || request.sections() == null || request.layoutObjects() == null
                || request.stagePoints() == null || request.stadiumDesign() != null) {
            throw new BusinessRuleException("Provide a complete 3D design for a regular hall.");
        }
        if (design.revision() != (previous == null ? 0 : previous.revision())) {
            throw new ConflictException("This design was changed elsewhere. Reload before editing.");
        }
        if (design.version() != 2) {
            throw new ConflictException("Reopen the layout before saving. Both editors now use the saved layout.");
        }
        if (previous == null && !hall.getStands().isEmpty()) {
            if (hall.getArchitectureTemplate() != null && !"STANDARD".equals(hall.getArchitectureTemplate())
                    && !"CUSTOM".equals(hall.getArchitectureTemplate())) {
                throw new ConflictException("Keep this venue template. Create a new layout for a custom room.");
            }
            // When first attaching a room to a V2 plan, do not overwrite a changed or unrelated plan.
            var submitted = request.seats().stream().map(SeatEditItem::id).collect(Collectors.toSet());
            var submittedSections = request.sections().stream().map(SectionItem::id).collect(Collectors.toSet());
            if (hall.getSeats().stream().anyMatch(s -> !submitted.contains(s.getId()))
                    || hall.getSections().stream().anyMatch(s -> !submittedSections.contains(s.getId()))) {
                throw new ConflictException("Save the room before removing existing seats or sections.");
            }
        } else if (previous == null && (!hall.getSeats().isEmpty() || !hall.getSections().isEmpty()
                || !hall.getLayoutElements().isEmpty() || hall.getStagePoints() != null && !hall.getStagePoints().isEmpty())) {
            throw new ConflictException("Assign the layout to surfaces in V2 first.");
        }
        StageOutline.validateRing(design.scene().outline(), request.layoutWidth(), request.layoutHeight(), "Room", 2000);
        // Both editors submit the same reconciled layout. No builder slot or recipe
        // participates in matching a chair, table or section to its physical parent.
        // A regenerated row may move a sold chair without changing its label.
        if (!hall.getSeats().isEmpty()) {
            var existing = hall.getSeats().stream().collect(Collectors.toMap(Seat::getId, Function.identity()));
            List<Long> moved = new ArrayList<>();
            for (var row : request.seats()) {
                var seat = existing.get(row.id());
                if (seat != null && (!Objects.equals(row.layoutX(), seat.getLayoutX())
                        || !Objects.equals(row.layoutY(), seat.getLayoutY())
                        || !Objects.equals(row.rotationDegrees(), seat.getRotationDegrees()))) {
                    moved.add(seat.getId());
                }
            }
            if (moved.stream().anyMatch(assigned::contains)) {
                throw new BusinessRuleException("Cannot move seats assigned to imported tickets. Use a new layout.");
            }
            rejectBookedSeats(moved, existing, "move");
        }
        hall.setHallDesign(design.nextRevision());
    }

    boolean usesTableLayout(Event event) {
        return event.getStatus() != EventStatus.DRAFT || event.isExternalSeatTickets()
                || !event.getTableOverrides().isEmpty() || sales.hasOrders(event.getId(), clock.instant());
    }

    void rejectBookedSeats(List<Long> ids, Map<Long, Seat> existing, String action) {
        if (ids.isEmpty()) return;
        List<Long> booked = sales.bookedSeats(ids);
        if (booked.isEmpty()) return;
        String labels = booked.stream().map(existing::get).map(Seat::getLabel).sorted()
                .collect(Collectors.joining(", "));
        throw new BusinessRuleException("Cannot " + action + " seats that have bookings: " + labels + ".");
    }

    static boolean reducesAdmission(SectionItem item, Integer oldCapacity) {
        return item.bookingMode() != SectionBookingMode.GENERAL_ADMISSION
                || oldCapacity != null && item.capacity() != null && item.capacity() < oldCapacity;
    }

    Set<Long> admissionReductions(Long hallId, List<SectionItem> items) {
        if (items == null) return Set.of();
        Map<Long, SectionItem> retained = new HashMap<>();
        for (var item : items) {
            if (item == null) throw new BusinessRuleException("Missing section.");
            if (item.id() != null && retained.put(item.id(), item) != null) {
                throw new BusinessRuleException("Duplicate section ID.");
            }
        }
        if (retained.isEmpty()) return Set.of();
        Set<Long> reductions = new HashSet<>();
        for (var section : hallRepository.findGaCapacities(hallId)) {
            var item = retained.get(section.getId());
            if (item != null && reducesAdmission(item, section.getCapacity())) reductions.add(item.id());
        }
        return reductions;
    }

    void validateSections(HallLayout hall, UpdateHallSeatsRequest request, Set<Long> reductions, List<Long> affected) {
        var existing = hall.getSections().stream().collect(Collectors.toMap(Section::getId, Function.identity()));
        var now = clock.instant();
        for (var item : request.sections()) {
            var old = existing.get(item.id());
            if (item.id() != null && old == null) throw ResourceNotFoundException.of("Section", item.id());
            if (item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION
                    && (item.capacity() == null || item.capacity() < 1)) {
                throw new BusinessRuleException("A general-admission section requires a capacity of at least 1.");
            }
            boolean surfaceAdmission = item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION
                    && (item.surfaceKey() == null ? old != null && old.surfaceKey() != null : !item.surfaceKey().isEmpty());
            if (!surfaceAdmission) TieredSeating.validate(item.bookingMode(), item.tiering());
            if (!surfaceAdmission && TieredSeating.isTerrace(item.tiering())) {
                var points = item.points();
                if (points == null || points.size() < 3 || points.stream().anyMatch(p -> p == null
                        || !Double.isFinite(p.x()) || !Double.isFinite(p.y()) || p.x() < 0 || p.y() < 0
                        || p.x() > request.layoutWidth() || p.y() > request.layoutHeight())
                        || SectionGeometry.area(points) < 1 || SectionGeometry.sectionArea(points).isEmpty()) {
                    throw new BusinessRuleException("Draw a terrace boundary inside the hall.");
                }
            }
            if (old == null || old.getBookingMode() != SectionBookingMode.GENERAL_ADMISSION
                    || !reducesAdmission(item, old.getCapacity())) continue;
            if (!reductions.contains(item.id())) {
                throw new ConflictException("Section capacity changed. Reopen the hall and try again.");
            }
            int capacity = item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION ? item.capacity() : 0;
            for (Long eventId : affected) {
                long occupied = sales.occupied(eventId, item.id(), now);
                if (capacity < occupied) {
                    throw new BusinessRuleException("Section " + old.getName() + " has " + occupied
                            + " booked or held tickets for event " + eventId + ".");
                }
            }
        }
    }

    // Under the layout lock, check the actual deletion diff. A confirmation is not a
    // general permission to empty the layout, move IDs, or drop a newly added surface.
    static Set<String> confirmedSurfaceRemovals(HallLayout hall, UpdateHallSeatsRequest request) {
        var keys = request.confirmedRemovedSurfaceKeys();
        if (keys == null || keys.isEmpty()) return Set.of();
        if (request.stands() == null || request.sections() == null) {
            throw new BusinessRuleException(SURFACE_DELETE_MISMATCH);
        }
        var removed = hall.getStands().stream().map(StandItem::key).collect(Collectors.toSet());
        request.stands().forEach(stand -> removed.remove(stand.key()));
        if (removed.size() != keys.size() || !removed.equals(new HashSet<>(keys))) {
            throw new ConflictException(SURFACE_DELETE_MISMATCH);
        }
        var keptSections = request.sections().stream().map(SectionItem::id)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (hall.getSections().stream().anyMatch(section -> removed.contains(section.surfaceKey())
                && keptSections.contains(section.getId()))) throw new BusinessRuleException(SURFACE_DELETE_MISMATCH);
        var keptSeats = request.seats().stream().map(SeatEditItem::id)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        for (Seat seat : hall.getSeats()) {
            if (removed.contains(seat.getStandKey())) {
                if (keptSeats.contains(seat.getId())) throw new BusinessRuleException(SURFACE_DELETE_MISMATCH);
            } else if (request.seats().isEmpty()) {
                throw new BusinessRuleException("Only delete seats on the confirmed surfaces. Reload and try again.");
            }
        }
        // A missing section on a surviving surface is not covered by an empty save.
        if (request.seats().isEmpty() && hall.getSections().stream().anyMatch(section ->
                !removed.contains(section.surfaceKey()) && !keptSections.contains(section.getId()))) {
            throw new BusinessRuleException(SURFACE_DELETE_MISMATCH);
        }
        return removed;
    }

    // Clearing the last surface must never allow an empty payload to erase floor inventory.
    // The usual booked-seat, ticket, and admission protection checks still apply.
    static boolean clearsSurfaceInventory(HallLayout hall, UpdateHallSeatsRequest request) {
        if (!request.seats().isEmpty() || request.sections() == null || request.stands() == null) return false;
        Set<String> empty = request.stands().stream().filter(StandItem::empty).map(StandItem::key).collect(Collectors.toSet());
        if (empty.isEmpty() || hall.getSeats().stream().anyMatch(s -> !empty.contains(s.getStandKey()))) return false;
        Set<Long> retained = request.sections().stream().map(SectionItem::id).filter(Objects::nonNull).collect(Collectors.toSet());
        return hall.getSections().stream().allMatch(s -> retained.contains(s.getId()) || empty.contains(s.surfaceKey()));
    }

    static boolean replacesWithTerraces(HallLayout hall, UpdateHallSeatsRequest request) {
        var items = request.sections();
        // Builder partitions survive as EMPTY when their inventory is removed.
        // Require a complete replacement for every previously seated surface,
        // including when an admission section already existed on that surface.
        if (request.hallDesign() != null && "CUSTOM_HALL".equals(request.architectureTemplate())
                && items != null && request.stands() != null
                && items.stream().anyMatch(item -> item.bookingMode() == SectionBookingMode.EMPTY)) {
            var surfaces = request.stands().stream().map(StandItem::key).collect(Collectors.toSet());
            Set<String> covered = new HashSet<>();
            boolean hasAdmission = false;
            for (var item : items) {
                if (item.surfaceKey() == null || !surfaces.contains(item.surfaceKey())) return false;
                if (item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION) hasAdmission = true;
                else if (item.bookingMode() != SectionBookingMode.EMPTY) return false;
                covered.add(item.surfaceKey());
            }
            return hasAdmission && hall.getSeats().stream().allMatch(seat -> covered.contains(seat.getStandKey()));
        }
        if (items == null || items.isEmpty() || items.stream().anyMatch(item -> !TieredSeating.isTerrace(item.tiering())
                && !(item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION && item.surfaceKey() != null
                    && !item.surfaceKey().isEmpty()))) {
            return false;
        }
        // The stadium builder names every block that is left, so standing places alone are a choice.
        if (request.stadiumDesign() != null && ArchitecturePolicy.BUILT_STADIUM.equals(request.architectureTemplate())) return true;
        // Splitting an existing admission surface creates new section IDs but does not
        // authorize an empty seat payload to remove unrelated chairs.
        var previous = hall.getSections().stream()
                .filter(s -> s.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION).toList();
        var previousIds = previous.stream().map(Section::getId).collect(Collectors.toSet());
        var previousSurfaces = previous.stream().map(Section::surfaceKey).filter(Objects::nonNull).collect(Collectors.toSet());
        return items.stream().anyMatch(item -> !previousSurfaces.contains(item.surfaceKey())
                && (item.id() == null || !previousIds.contains(item.id())));
    }
}
