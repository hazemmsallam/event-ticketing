package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.LayoutSurface;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SurfaceType;
import com.eventticketing.catalog.domain.VenueTable;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.LayoutObjectItem;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.repository.EventPricingRepository;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Coordinates one save. Lock events before the layout, and flush dependent rows before deleting parents. */
@lombok.RequiredArgsConstructor
final class LayoutEditor {
    private final HallLayoutRepository hallRepository;
    private final EventPricingRepository eventPricingRepository;
    private final EventRepository events;
    private final LayoutSales sales;
    private final Clock clock;
    private final LayoutUsageGuard guard;
    private final ArchitecturePolicy architecture;

    private record LockedLayout(HallLayout hall, List<Event> affected, Set<Long> assignedSeats,
            Set<Long> admissionReductions, Map<String, HallTables.Table> previousTables, TableEditGuard tableGuard) {}

    HallResponse updateSeats(Long id, UpdateHallSeatsRequest request, EntityManager entityManager) {
        var sections = new SectionEditor(sales, eventPricingRepository, entityManager);
        var layout = lockAndSnapshot(id, request);
        var hall = layout.hall();
        var removedSurfaces = LayoutUsageGuard.confirmedSurfaceRemovals(hall, request);
        guardInventory(layout, request, !removedSurfaces.isEmpty());
        configureCanvas(hall, request);

        var seats = new SeatEditor(guard, entityManager);
        var changes = seats.prepare(hall, request, layout.assignedSeats());
        // A query can flush new seats before their sections exist. Resolve removals first.
        if (request.sections() != null) sections.releaseRemovedSections(hall, request.sections(), layout.affected());
        removeOmittedTables(layout, request, changes, entityManager);
        sections.removeSurfaceSections(hall, removedSurfaces);

        var seatItems = seats.apply(hall, request, changes);
        applySectionsAndObjects(layout, request, sections, seatItems);
        validateAndRecomputeCapacity(layout, request, !removedSurfaces.isEmpty());
        reconcileFloorAndFlush(hall, entityManager);
        return HallResponse.from(hall);
    }

    private LockedLayout lockAndSnapshot(Long id, UpdateHallSeatsRequest request) {
        // Serialize changes to existing seat numbers with new bookings. Take
        // event locks before the hall lock, in the same order as ticket imports.
        var reductions = guard.admissionReductions(id, request.sections());
        boolean editsExistingSeats = request.seats().stream().anyMatch(item -> item.id() != null);
        boolean submitsTables = request.layoutObjects() != null
                && request.layoutObjects().stream().anyMatch(item -> item.objectType() == null
                        || item.objectType() == LayoutObjectType.TABLE || item.tableKey() != null);
        boolean lockEvents = !reductions.isEmpty() || editsExistingSeats || submitsTables
                || request.stands() != null
                || (request.sections() != null && request.sections().stream()
                        .anyMatch(s -> s.surfaceKey() != null || HallStands.raised(s.tiering())))
                || request.seats().stream().anyMatch(item -> item.standKey() != null && !item.standKey().isEmpty())
                || hallRepository.countTables(id) > 0;
        var affected = lockEvents ? events.findByLayoutForUpdate(id) : List.<Event>of();
        HallLayout hall = hallRepository.findByIdForUpdate(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Hall", id));
        Set<Long> assigned = sales.assignedSeats(id);
        guard.applyHallDesign(hall, request, assigned);
        if (!hall.isSeated()) {
            throw new BusinessRuleException("Only seated halls have a seat layout.");
        }
        var previousTables = HallTables.snapshot(hall);
        // Read occupancy before mutating managed objects. A later query could auto-flush
        // a table deletion while overrides or imported table passes still reference it.
        boolean hasTables = submitsTables || !hall.getTables().isEmpty();
        if (hasTables && !lockEvents) {
            throw new ConflictException("Tables changed while saving. Reload the layout and try again.");
        }
        var guarded = hasTables ? affected.stream().filter(guard::usesTableLayout).toList() : List.<Event>of();
        var tableGuard = guarded.isEmpty() ? null : TableEditGuard.snapshot(hall, guarded, assigned, sales, clock.instant());
        return new LockedLayout(hall, affected, assigned, reductions, previousTables, tableGuard);
    }

    private void guardInventory(LockedLayout layout, UpdateHallSeatsRequest request, boolean removingSurfaces) {
        var hall = layout.hall();
        if (request.sections() != null) {
            guard.validateSections(hall, request, layout.admissionReductions(),
                    layout.affected().stream().map(Event::getId).toList());
        }
        // Empty requests cannot erase a populated room. A deliberate conversion
        // to capacity-only terraces or chairless tables still runs all seat protection checks.
        boolean clearing = LayoutUsageGuard.clearsSurfaceInventory(hall, request)
                && layout.affected().stream().allMatch(e -> e.getStatus() == EventStatus.DRAFT);
        if (clearing || removingSurfaces || !request.seats().isEmpty()) return;
        if (!hall.getSeats().isEmpty() && !LayoutUsageGuard.replacesWithTerraces(hall, request)
                && !HallTables.explicitChairlessTable(request.layoutObjects(), layout.previousTables())) {
            throw new BusinessRuleException("An empty layout cannot replace existing seats.");
        }
        if (request.sections() != null
                && request.sections().stream().noneMatch(item -> item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION)
                && hall.getSections().stream().anyMatch(section -> TieredSeating.isTerrace(section.getTiering())
                        || section.surfaceKey() != null && section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION)) {
            throw new BusinessRuleException("An empty layout cannot replace existing terraces.");
        }
    }

    private void removeOmittedTables(LockedLayout layout, UpdateHallSeatsRequest request,
            SeatEditor.Changes changes, EntityManager entityManager) {
        var hall = layout.hall();
        if (request.layoutObjects() == null || hall.getTables().isEmpty()) return;
        // Free unique table keys and dependent foreign keys before replacing sections.
        var retained = request.layoutObjects().stream()
                .filter(item -> item.objectType() == null || item.objectType() == LayoutObjectType.TABLE)
                .map(LayoutObjectItem::id).filter(Objects::nonNull).collect(Collectors.toSet());
        var removed = hall.getTables().stream().filter(t -> !retained.contains(t.getId())).collect(Collectors.toSet());
        if (removed.isEmpty()) return;
        if (layout.tableGuard() != null) {
            layout.previousTables().values().stream()
                    .filter(t -> removed.contains(t.object())).forEach(layout.tableGuard()::checkRemoval);
        }
        for (var item : request.seats()) {
            Seat seat = changes.existing().get(item.id());
            if (seat == null || !removed.contains(seat.getTable())) continue;
            if (item.tableKey() == null) {
                throw new BusinessRuleException("Detach the chairs before removing their table.");
            }
            seat.setTable(null);
        }
        hall.getTables().removeAll(removed);
        entityManager.flush();
    }

    private void applySectionsAndObjects(LockedLayout layout, UpdateHallSeatsRequest request,
            SectionEditor sections, Map<Seat, SeatEditItem> seatItems) {
        var hall = layout.hall();
        var sectionsByKey = assignSections(hall, request, sections, seatItems, layout.assignedSeats());
        if (request.layoutObjects() != null) {
            LayoutElementEditor.reconcileLayoutObjects(hall, request.layoutObjects(), sectionsByKey,
                    request.layoutWidth(), request.layoutHeight());
        }
        seatItems.forEach((seat, item) -> {
            if (seat.getSection() == null) throw new BusinessRuleException("Choose a section for seat " + seat.getLabel() + ".");
            if (item.standKey() != null && !item.standKey().isEmpty() && !item.standKey().equals(seat.getStandKey()))
                throw new BusinessRuleException("Seat " + seat.getLabel() + " is on the wrong surface for its section.");
        });
        HallTables.assignChairs(hall, seatItems);
        if (request.sections() != null) HallStands.promoteLegacy(hall);
    }

    private void validateAndRecomputeCapacity(LockedLayout layout, UpdateHallSeatsRequest request, boolean removingSurfaces) {
        var hall = layout.hall();
        for (VenueTable table : hall.getTables()) {
            if (table.getSection() == null || table.getSurface() == null || table.getSurface().getType() != SurfaceType.FLAT)
                throw new BusinessRuleException("Choose a section on a flat surface for every table.");
        }
        HallStands.validate(hall);
        RoomBounds.validate(hall);
        HallStands.checkLivePrices(hall, layout.affected(), removingSurfaces);
        long chairlessPlaces = HallTables.validate(hall, layout.previousTables(), request.layoutObjects());
        LayoutRules.validateAssignmentPositions(hall);
        LayoutRules.recomputeCapacity(hall, chairlessPlaces);
        if (removingSurfaces && hall.getCapacity() == 0 && layout.affected().stream()
                .anyMatch(e -> e.getStatus() == EventStatus.PUBLISHED || e.getStatus() == EventStatus.SOLD_OUT)) {
            throw new BusinessRuleException("A published event must keep a bookable section. Keep capacity or use another layout.");
        }
        if (layout.tableGuard() != null) {
            layout.tableGuard().check(hall, layout.previousTables(), Boolean.TRUE.equals(request.confirmTableChanges()));
        }
    }

    private void reconcileFloorAndFlush(HallLayout hall, EntityManager entityManager) {
        // Resolve physical membership before pruning the implicit floor. Hibernate
        // must flush child FK changes before orphan removal of an existing floor.
        if (hall.getSurfaces().stream().anyMatch(s -> LayoutSurface.FLOOR.equals(s.getKey()) && s.getId() != null)) {
            entityManager.flush();
        }
        hall.reconcileFloor();
        entityManager.flush();
    }

    private Map<String, Section> assignSections(HallLayout hall, UpdateHallSeatsRequest request,
            SectionEditor sections, Map<Seat, SeatEditItem> seatItems, Set<Long> assigned) {
        // Resolve explicit section keys after both saved and new sections are available.
        Map<String, Section> sectionsByKey = Map.of();
        if (request.sections() != null) {
            Map<Long, Long> originalSectionIds = new HashMap<>();
            for (Seat seat : hall.getSeats()) {
                if (seat.getId() != null) {
                    originalSectionIds.put(seat.getId(), seat.getSection() == null ? null : seat.getSection().getId());
                }
            }
            sectionsByKey = sections.reconcileSections(hall, request.sections(), request.stands(), seatItems);
            sections.assignSeatsToSections(hall, seatItems, sectionsByKey);
            List<Long> reassignedSeats = hall.getSeats().stream()
                    .filter(seat -> originalSectionIds.containsKey(seat.getId()))
                    .filter(seat -> {
                        Section current = seat.getSection();
                        return current != null && current.getId() == null
                                || !Objects.equals(originalSectionIds.get(seat.getId()),
                                        current == null ? null : current.getId());
                    })
                    .map(Seat::getId)
                    .toList();
            if (reassignedSeats.stream().anyMatch(assigned::contains)) {
                throw new BusinessRuleException("Cannot change the section of a seat with an imported ticket.");
            }
            if (!reassignedSeats.isEmpty() && !sales.bookedSeats(reassignedSeats).isEmpty()) {
                throw new BusinessRuleException("Cannot change the section of a seat that has bookings.");
            }
        }
        seatItems.forEach((seat, item) -> {
            if (seat.getSection() == null) seat.setDraftSectionName(LayoutRules.normalizeSectionName(item.sectionName()));
        });
        if (request.sections() == null) sections.reconcileSurfaces(hall, request.stands(), seatItems);
        return sectionsByKey;
    }

    private void configureCanvas(HallLayout hall, UpdateHallSeatsRequest request) {
        int canvasWidth = request.layoutWidth();
        int canvasHeight = request.layoutHeight();
        List<PointItem> stage = request.stagePoints() == null ? hall.getStagePoints() : request.stagePoints();
        StageOutline.validate(stage, canvasWidth, canvasHeight);
        String previousTemplate = hall.getArchitectureTemplate();
        hall.configureArchitecture(request.architectureTemplate(), request.venueStyle());
        if (!previousTemplate.equals(hall.getArchitectureTemplate())) {
            hall.setArchitecture(architecture.requireEnabledTemplate(hall.getArchitectureTemplate(), hall.getHallType()));
        } else if (hall.getArchitecture() != null) {
            architecture.requireCompatible(hall.getArchitecture(), hall.getHallType());
        }
        if (request.stadiumDesign() != null) hall.setStadiumDesign(request.stadiumDesign());
        // Another template has no use for these choices. A built stadium cannot be drawn without them.
        if (!ArchitecturePolicy.BUILT_STADIUM.equals(hall.getArchitectureTemplate())) hall.setStadiumDesign(null);
        else if (hall.getStadiumDesign() == null) {
            throw new BusinessRuleException("Build the stadium first, or choose another template.");
        }
        if (request.stagePoints() != null) {
            hall.setStagePoints(stage.isEmpty() ? null : new ArrayList<>(stage));
        }
        hall.resizeCanvas(canvasWidth, canvasHeight);
    }
}
