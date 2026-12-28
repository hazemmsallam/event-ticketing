package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.SeatNumberingScheme;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.eventticketing.catalog.domain.VenueTable;
import com.eventticketing.catalog.dto.CreateHallLayoutRequest;
import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.HallLayoutResponse;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.HallSummaryResponse;
import com.eventticketing.catalog.dto.SeatLayoutItem;
import com.eventticketing.catalog.dto.SurfaceResponse;
import com.eventticketing.catalog.dto.UpdateHallRequest;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.dto.UpdateSeatLayoutRequest;
import com.eventticketing.catalog.repository.EventPricingRepository;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class HallService {

    private final ArchitecturePolicy architecture;
    private final HallLayoutRepository hallRepository;
    private final EventRepository events;
    private final LayoutEditor editor;

    @PersistenceContext
    private EntityManager entityManager;

    public HallService(HallLayoutRepository hallRepository, EventPricingRepository pricing,
                       EventRepository events, LayoutSales sales, Clock clock) {
        this.hallRepository = hallRepository;
        this.events = events;
        this.architecture = new ArchitecturePolicy(hallRepository);
        var guard = new LayoutUsageGuard(hallRepository, sales, clock);
        this.editor = new LayoutEditor(hallRepository, pricing, events, sales, clock, guard, architecture);
    }

    @Transactional
    public HallResponse create(CreateHallRequest request) {
        HallLayout hall = new HallLayout();
        hall.setName(request.name());
        VenueLocation.setLocation(hall, request.address(), request.googleMapsUrl());
        hall.setSeated(request.seated());
        if (request.hallType() != null) hall.setHallType(request.hallType());

        if (hall.getHallType() != HallType.REGULAR) {
            hall.setArchitectureTemplate("CUSTOM");
            hall.setArchitecture(architecture.requireEnabledTemplate("CUSTOM", hall.getHallType()));
        }
        if (request.seated()) {
            populateSeatedHall(hall, request);
        } else {
            if (request.capacity() == null || request.capacity() < 1) {
                throw new BusinessRuleException("A non-seated hall requires a capacity of at least 1.");
            }
            hall.setCapacity(request.capacity());
            addDefaultSection(hall, SectionBookingMode.GENERAL_ADMISSION, request.capacity());
        }

        HallLayout saved = hallRepository.save(hall);
        return HallResponse.from(saved);
    }

    private void populateSeatedHall(HallLayout hall, CreateHallRequest request) {
        Integer rows = request.numRows();
        Integer cols = request.numColumns();

        SeatNumberingScheme scheme = request.numberingScheme() != null ? request.numberingScheme()
                : SeatNumberingScheme.ALPHA_ROW_NUMERIC_SEAT;
        hall.setNumberingScheme(scheme);

        // A blank room has no full-canvas section blocking the first custom zone.
        if (rows == null || rows < 1 || cols == null || cols < 1) {
            return;
        }

        hall.setCapacity(rows * cols);
        hall.resizeCanvas(defaultLayoutWidth(cols), defaultLayoutHeight(rows));
        Section defaultSection = addDefaultSection(hall, SectionBookingMode.SEATED, null);

        for (int r = 1; r <= rows; r++) {
            String rowLabel = RowLabels.of(r);
            for (int c = 1; c <= cols; c++) {
                Seat seat = new Seat();
                seat.setRowLabel(rowLabel);
                seat.setRowIndex(r);
                seat.setSeatNumber(c);
                seat.setLabel(rowLabel + c);
                seat.setSection(defaultSection);
                applyDefaultLayout(seat, rows, cols, hall.getLayoutWidth());
                hall.addSeat(seat);
            }
        }
    }

    private Section addDefaultSection(HallLayout hall, SectionBookingMode mode, Integer capacity) {
        Section section = new Section();
        section.setName(mode == SectionBookingMode.SEATED ? "Main Section" : "General Admission");
        section.setBookingMode(mode);
        section.setCapacity(mode == SectionBookingMode.GENERAL_ADMISSION ? capacity : null);
        section.setShapeKind(SectionShape.RECTANGLE);
        section.setColor("#64748B");
        section.setSurface(hall.gridFloor());
        hall.addSection(section);
        section.setPoints(new ArrayList<>(section.getSurface().getPoints()));
        return section;
    }

    @Transactional
    public HallResponse update(Long id, UpdateHallRequest request) {
        HallLayout hall = lockLayout(venueId(id));
        if (request.hallType() != null && request.hallType() != hall.getHallType()) {
            for (HallLayout layout : hallRepository.lockVenueLayouts(hall.getId())) {
                if (!layout.getArchitecture().getHallTypes().contains(request.hallType())) {
                    throw new BusinessRuleException("Layout '" + layout.getLayoutName()
                            + "' is incompatible with the new hall type. Switch its architecture to Custom first.");
                }
            }
        }
        hall.setName(request.name());
        VenueLocation.setLocation(hall, request.address(), request.googleMapsUrl());
        if (request.hallType() != null) hall.setHallType(request.hallType());
        return HallResponse.from(hall);
    }

    @Transactional
    public HallResponse updateLayout(Long id, UpdateSeatLayoutRequest request) {
        HallLayout hall = lockLayout(id);
        if (hall.getHallDesign() != null) {
            throw new BusinessRuleException("Reload the layout and save from V2 or Hall Builder 3D.");
        }
        if (!hall.isSeated()) {
            throw new BusinessRuleException("Only seated halls have a seat layout.");
        }

        StageOutline.validate(hall.getStagePoints(), request.layoutWidth(), request.layoutHeight());
        hall.resizeCanvas(request.layoutWidth(), request.layoutHeight());

        Map<Long, Seat> seatsById = hall.getSeats().stream()
                .collect(Collectors.toMap(Seat::getId, Function.identity()));
        Set<Long> seen = new HashSet<>();
        for (SeatLayoutItem item : request.seats()) {
            if (!seen.add(item.id())) {
                throw new BusinessRuleException("Duplicate seat layout item: " + item.id() + ".");
            }
            Seat seat = seatsById.get(item.id());
            if (seat == null) {
                throw ResourceNotFoundException.of("Seat", item.id());
            }
            LayoutRules.validateSeatLayout(item, request.layoutWidth(), request.layoutHeight());
            seat.setLayoutX(item.layoutX());
            seat.setLayoutY(item.layoutY());
            seat.setRotationDegrees(item.rotationDegrees());
            seat.setLayoutWidth(item.layoutWidth());
            seat.setLayoutHeight(item.layoutHeight());
            if (seat.getSection() == null) seat.setDraftSectionName(LayoutRules.normalizeSectionName(item.sectionName()));
        }
        HallStands.validate(hall);
        for (VenueTable table : hall.getTables()) {
            if (table.getSection() == null) continue;
            var surface = table.getSection().getSurface();
            if (surface == null || surface.getType() != com.eventticketing.catalog.domain.SurfaceType.FLAT) {
                throw new BusinessRuleException("Choose a flat surface for the table section.");
            }
        }
        return HallResponse.from(hall);
    }

    /**
     * Reconciles a seated hall against the full desired seat set: updates seats
     * sent with an id, creates those sent without one, and deletes existing seats
     * left out of the request. Bookings and imported tickets protect the seat
     * identity while still allowing adjustments to its position.
     * Recomputes the layout capacity afterwards.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public HallResponse updateSeats(Long id, UpdateHallSeatsRequest request) {
        return editor.updateSeats(id, request, entityManager);
    }

    /** Explicit venue deletion. A layout-only request must never cascade to siblings. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteVenue(Long id) {
        HallLayout root = lockLayout(id);
        if (!root.isOriginalLayout()) {
            throw new BusinessRuleException("Select the hall itself to delete all layouts.");
        }
        var layouts = hallRepository.listLayouts(id).stream()
                .map(item -> layoutIn(root, item.id())).toList();
        for (HallLayout layout : layouts) {
            if (events.existsByLayoutId(layout.getId())) {
                throw new BusinessRuleException("Cannot delete this hall. A layout is linked to an event. No layouts were deleted.");
            }
        }
        root.setDefaultLayout(null);
        entityManager.flush();
        layouts.forEach(this::removeLayout);
        entityManager.flush();
        entityManager.remove(root.venue());
    }

    @Transactional
    public void delete(Long id) {
        HallLayout root = lockLayout(venueId(id));
        if (id.equals(root.getId()) && hallRepository.hasAdditionalLayouts(id)) {
            throw new BusinessRuleException("This hall still has other layouts. Remove those layouts first.");
        }
        if (root.getDefaultLayout() != null && root.getDefaultLayout().getId().equals(id)) {
            throw new BusinessRuleException("Choose a different default layout before deleting this one.");
        }
        if (events.existsByLayoutId(id)) {
            throw new BusinessRuleException("This layout is linked to an event and cannot be deleted.");
        }
        HallLayout layout = layoutIn(root, id);
        removeLayout(layout);
        if (layout.isOriginalLayout()) {
            entityManager.flush();
            entityManager.remove(layout.venue());
        }
    }

    private void removeLayout(HallLayout layout) {
        // Seats reference tables and sections, which in turn reference surfaces.
        layout.getSeats().clear();
        entityManager.flush();
        layout.getTables().clear();
        entityManager.flush();
        layout.getSections().clear();
        entityManager.flush();
        hallRepository.delete(layout);
    }

    @Transactional(readOnly = true)
    public List<HallSummaryResponse> list() {
        return hallRepository.findVenues().stream()
                .map(root -> root.getDefaultLayout() == null ? root : root.getDefaultLayout())
                .map(HallSummaryResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<HallLayoutResponse> layouts(Long id) {
        return hallRepository.listLayouts(venueId(id));
    }

    /** Clones the last saved state, never an editor draft or an event's sales data. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public HallLayoutResponse createLayout(Long sourceId, CreateHallLayoutRequest request, boolean clone) {
        HallLayout root = lockLayout(venueId(sourceId));
        HallLayout source = layoutIn(root, sourceId);
        if (!root.isSeated()) {
            throw new BusinessRuleException("Layouts are available for seated halls only.");
        }
        String name = request.name().strip();
        if (name.isEmpty() || name.length() > 100) {
            throw new BusinessRuleException("Use a layout name between 1 and 100 characters.");
        }
        if (hallRepository.countLayoutName(root.getId(), name) > 0) {
            throw new BusinessRuleException("This hall already has a layout with that name. Choose another name.");
        }
        HallLayout layout;
        if (clone) {
            layout = HallLayoutCloner.copyOf(source);
        } else {
            layout = new HallLayout();
            layout.setSeated(true);
            layout.setNumberingScheme(source.getNumberingScheme());
            layout.resizeCanvas(source.getLayoutWidth(), source.getLayoutHeight());
            layout.setVenueStyle(source.getVenueStyle());
            // An empty layout has no stadium yet. Its shape is chosen in the stadium builder.
            layout.setArchitectureTemplate(ArchitecturePolicy.BUILT_STADIUM.equals(source.getArchitectureTemplate())
                    ? "CUSTOM" : source.getArchitectureTemplate());
        }
        layout.setArchitecture(architecture.requireEnabledTemplate(layout.getArchitectureTemplate(), root.getHallType()));
        layout.setVenue(root.venue());
        layout.setLayoutName(name);
        hallRepository.saveAndFlush(layout);
        if (request.defaultLayout()) root.setDefaultLayout(layout);
        return layoutSummary(root.getId(), layout.getId());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public HallLayoutResponse setDefaultLayout(Long id) {
        HallLayout root = lockLayout(venueId(id));
        HallLayout selected = layoutIn(root, id);
        root.setDefaultLayout(selected == root ? null : selected);
        return layoutSummary(root.getId(), id);
    }

    private HallLayoutResponse layoutSummary(Long hallId, Long id) {
        return hallRepository.listLayouts(hallId).stream().filter(item -> item.id().equals(id))
                .findFirst().orElseThrow(() -> ResourceNotFoundException.of("Layout", id));
    }

    // Caller holds the event lock first on update. A missing field on a legacy PUT
    // preserves the event's exact layout even if the venue default has since changed.
    HallLayout resolveEventLayout(Long hallId, Long layoutId, HallLayout current) {
        HallLayout root = lockLayout(hallId);
        if (!root.isOriginalLayout()) {
            throw new BusinessRuleException("Select the venue as hallId and its layout as layoutId.");
        }
        if (layoutId == null) {
            layoutId = current != null && venueId(current.getId()).equals(hallId)
                    ? current.getId() : root.venue().preferredLayoutId();
        }
        return layoutIn(root, layoutId);
    }

    private Long venueId(Long id) {
        return hallRepository.findVenueId(id).orElseThrow(() -> ResourceNotFoundException.of("Hall", id));
    }

    private HallLayout lockLayout(Long id) {
        return hallRepository.findByIdForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Layout", id));
    }

    private HallLayout layoutIn(HallLayout root, Long id) {
        if (id.equals(root.getId())) return root;
        HallLayout selected = lockLayout(id);
        if (!root.getId().equals(selected.venue().getId())) {
            throw new BusinessRuleException("The selected layout does not belong to this hall.");
        }
        return selected;
    }

    @Transactional(readOnly = true)
    public List<SurfaceResponse> surfaces(Long id) {
        return SurfaceResponse.forLayout(getEntity(id));
    }

    @Transactional(readOnly = true)
    public HallResponse get(Long id) {
        return HallResponse.from(getEntity(id));
    }

    @Transactional(readOnly = true)
    public HallLayout getEntity(Long id) {
        return hallRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Hall", id));
    }

    private int defaultLayoutWidth(int cols) {
        return Math.max(820, cols * 64 + 360);
    }

    private int defaultLayoutHeight(int rows) {
        return Math.max(560, rows * 58 + 270);
    }

    private void applyDefaultLayout(Seat seat, int rows, int cols, int canvasWidth) {
        int seatWidth = 42;
        int seatHeight = 38;
        int gapX = 58;
        int gapY = 52;
        int rowWidth = (cols - 1) * gapX + seatWidth;
        int startX = Math.max(70, (canvasWidth - rowWidth) / 2);
        int startY = 150;
        double centerSeat = (cols + 1) / 2.0;
        int arcOffset = (int) Math.round(Math.pow(seat.getSeatNumber() - centerSeat, 2) * 1.35);
        int rowFan = (int) Math.round((seat.getRowIndex() - (rows + 1) / 2.0) * 3.0);

        seat.setLayoutX(startX + (seat.getSeatNumber() - 1) * gapX + rowFan);
        seat.setLayoutY(startY + (seat.getRowIndex() - 1) * gapY + arcOffset);
        seat.setRotationDegrees(rowFan / 2);
        seat.setLayoutWidth(seatWidth);
        seat.setLayoutHeight(seatHeight);
    }

}
