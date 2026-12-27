package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.Hall;
import com.eventticketing.catalog.domain.LayoutSurface;
import com.eventticketing.catalog.domain.LayoutElement;
import com.eventticketing.catalog.domain.LayoutObject;
import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.VenueTable;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.SeatNumberingScheme;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.eventticketing.catalog.domain.TableShape;
import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.CreateHallLayoutRequest;
import com.eventticketing.catalog.dto.HallLayoutResponse;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.HallSummaryResponse;
import com.eventticketing.catalog.dto.LayoutObjectItem;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SectionItem;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.catalog.dto.SurfaceResponse;
import com.eventticketing.catalog.dto.ShapeBox;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.SeatLayoutItem;
import com.eventticketing.catalog.dto.UpdateHallRequest;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.dto.UpdateSeatLayoutRequest;
import com.eventticketing.catalog.repository.EventPricingRepository;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallRepository;
import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.domain.ArchitectureTemplate;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import com.eventticketing.reservation.repository.SeatTicketStockRepository;
import com.eventticketing.reservation.config.ReservationProperties;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class HallService {

	/** The template of stadiums made with the stadium builder. */
	private static final String BUILT_STADIUM = "CUSTOM_STADIUM";

	private final HallRepository hallRepository;
	private final BookingSeatRepository bookingSeatRepository;
	private final BookingRepository bookingRepository;
	private final EventPricingRepository eventPricingRepository;
	private final SeatTicketStockRepository ticketStock;
	private final EventRepository events;
	private final Clock clock;
	private final ReservationProperties policy;

	@PersistenceContext
	private EntityManager entityManager;

	public HallService(HallRepository hallRepository, BookingSeatRepository bookingSeatRepository,
			BookingRepository bookingRepository, EventPricingRepository eventPricingRepository,
			SeatTicketStockRepository ticketStock, EventRepository events, Clock clock, ReservationProperties policy) {
		this.policy = policy;
		this.ticketStock = ticketStock;
		this.events = events;
		this.clock = clock;
		this.hallRepository = hallRepository;
		this.bookingSeatRepository = bookingSeatRepository;
		this.bookingRepository = bookingRepository;
		this.eventPricingRepository = eventPricingRepository;
	}

    // A missing field from an older client preserves the pin. An empty field explicitly clears it.
    private void setLocation(Hall hall, String address, String link) {
        String label = address == null ? "" : address.strip();
        if (label.length() > 255 || label.matches("(?i)^https?://.*")) {
            throw new BusinessRuleException("Enter a street address and put the link in Google Maps.");
        }
        hall.setAddress(label.isEmpty() ? null : label);
        if (link == null) return;
        String url = link.strip();
        if (!url.isEmpty() && !isGoogleMapsLink(url)) {
            throw new BusinessRuleException("Paste a valid Google Maps location link.");
        }
        if (!url.isEmpty() && label.isEmpty()) {
            throw new BusinessRuleException("Enter the address to show on mobile.");
        }
        hall.venue().setGoogleMapsUrl(url.isEmpty() ? null : url);
    }

    static boolean isGoogleMapsLink(String value) {
        if (value == null || value.length() > 2048) return false;
        try {
            var uri = java.net.URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getPort() != -1) return false;
            String path = uri.getRawPath();
            boolean query = uri.getRawQuery() != null && !uri.getRawQuery().isBlank();
            return switch (uri.getHost().toLowerCase(java.util.Locale.ROOT)) {
                case "maps.app.goo.gl" -> path.matches("/[A-Za-z0-9_-]+/?");
                case "goo.gl" -> path.matches("/maps/[A-Za-z0-9_-]+/?");
                case "maps.google.com", "maps.google.jo" ->
                        (path.isEmpty() || path.equals("/")) && query || hasMapTarget(path, query);
                case "google.com", "www.google.com", "google.jo", "www.google.jo" -> hasMapTarget(path, query);
                default -> false;
            };
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean hasMapTarget(String path, boolean query) {
        return path.startsWith("/maps/") && path.length() > 6
                || (path.equals("/maps") || path.equals("/maps/")) && query;
    }

	@Transactional
	public HallResponse create(CreateHallRequest request) {
		Hall hall = new Hall();
		hall.setName(request.name());
		setLocation(hall, request.address(), request.googleMapsUrl());
		hall.setSeated(request.seated());
		if (request.hallType() != null) hall.setHallType(request.hallType());

		if (hall.getHallType() != HallType.REGULAR) {
			hall.setArchitectureTemplate("CUSTOM");
			hall.setArchitecture(requireEnabledTemplate("CUSTOM", hall.getHallType()));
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

		Hall saved = hallRepository.save(hall);
		return HallResponse.from(saved);
	}

	private void populateSeatedHall(Hall hall, CreateHallRequest request) {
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

	private Section addDefaultSection(Hall hall, SectionBookingMode mode, Integer capacity) {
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
		Hall hall = lockLayout(venueId(id));
		if (request.hallType() != null && request.hallType() != hall.getHallType()) {
			for (Hall layout : hallRepository.lockVenueLayouts(hall.getId())) {
				if (!layout.getArchitecture().getHallTypes().contains(request.hallType())) {
					throw new BusinessRuleException("Layout '" + layout.getLayoutName()
							+ "' is incompatible with the new hall type. Switch its architecture to Custom first.");
				}
			}
		}
		hall.setName(request.name());
		setLocation(hall, request.address(), request.googleMapsUrl());
		if (request.hallType() != null) hall.setHallType(request.hallType());
		return HallResponse.from(hall);
	}

	@Transactional
	public HallResponse updateLayout(Long id, UpdateSeatLayoutRequest request) {
		Hall hall = lockLayout(id);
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
			validateSeatLayout(item, request.layoutWidth(), request.layoutHeight());
			seat.setLayoutX(item.layoutX());
			seat.setLayoutY(item.layoutY());
			seat.setRotationDegrees(item.rotationDegrees());
			seat.setLayoutWidth(item.layoutWidth());
			seat.setLayoutHeight(item.layoutHeight());
			if (seat.getSection() == null) seat.setDraftSectionName(normalizeSectionName(item.sectionName()));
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
		// Serialize changes to existing seat numbers with new bookings. Take
		// event locks before the hall lock, in the same order as ticket imports.
		var reductions = admissionReductions(id, request.sections());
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
		var affected = lockEvents ? events.findByHallForUpdate(id) : List.<Event>of();
		Hall hall = hallRepository.findByIdForUpdate(id)
				.orElseThrow(() -> ResourceNotFoundException.of("Hall", id));
		Set<Long> assigned = ticketStock.protectedSeatIds(id);
        applyHallDesign(hall, request, assigned);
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
		var guarded = hasTables ? affected.stream().filter(this::usesTableLayout).toList() : List.<Event>of();
		var tableGuard = guarded.isEmpty() ? null : new TableEditGuard(hall, guarded, bookingRepository,
				bookingSeatRepository, ticketStock, assigned, policy, clock.instant());
		if (request.sections() != null) {
			validateSections(hall, request, reductions, affected.stream().map(Event::getId).toList());
		}
		// Empty requests cannot erase a populated room. A deliberate conversion
		// to capacity-only terraces or chairless tables still runs all seat protection checks.
		boolean clearing = clearsSurfaceInventory(hall, request) && affected.stream().allMatch(e -> e.getStatus() == EventStatus.DRAFT);
		if (!clearing && request.seats().isEmpty() && !hall.getSeats().isEmpty() && !replacesWithTerraces(hall, request)
				&& !HallTables.explicitChairlessTable(request.layoutObjects(), previousTables)) {
			throw new BusinessRuleException("An empty layout cannot replace existing seats.");
		}
		if (!clearing && request.seats().isEmpty() && request.sections() != null
				&& request.sections().stream().noneMatch(item -> item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION)
				&& hall.getSections().stream().anyMatch(section -> TieredSeating.isTerrace(section.getTiering())
						|| section.surfaceKey() != null && section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION)) {
			throw new BusinessRuleException("An empty layout cannot replace existing terraces.");
		}

		int canvasWidth = request.layoutWidth();
		int canvasHeight = request.layoutHeight();
		List<PointItem> stage = request.stagePoints() == null ? hall.getStagePoints() : request.stagePoints();
		StageOutline.validate(stage, canvasWidth, canvasHeight);
		String previousTemplate = hall.getArchitectureTemplate();
		hall.configureArchitecture(request.architectureTemplate(), request.venueStyle());
		if (!previousTemplate.equals(hall.getArchitectureTemplate())) {
			hall.setArchitecture(requireEnabledTemplate(hall.getArchitectureTemplate(), hall.getHallType()));
		} else if (hall.getArchitecture() != null) {
			requireCompatible(hall.getArchitecture(), hall.getHallType());
		}
		if (request.stadiumDesign() != null) hall.setStadiumDesign(request.stadiumDesign());
		// Another template has no use for these choices. A built stadium cannot be drawn without them.
		if (!BUILT_STADIUM.equals(hall.getArchitectureTemplate())) hall.setStadiumDesign(null);
		else if (hall.getStadiumDesign() == null) {
			throw new BusinessRuleException("Build the stadium first, or choose another template.");
		}
		if (request.stagePoints() != null) {
			hall.setStagePoints(stage.isEmpty() ? null : new ArrayList<>(stage));
		}
		hall.resizeCanvas(canvasWidth, canvasHeight);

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
			validateSeatGeometry(item.layoutX(), item.layoutY(), item.layoutWidth(), item.layoutHeight(),
					item.rotationDegrees(), canvasWidth, canvasHeight);
		}
		rejectBookedSeats(renumbered, existingById, "rename or renumber");

		// Delete existing seats not referenced by the request (blocked if they have
		// bookings).
		List<Long> toDelete = existingById.keySet().stream().filter(existingId -> !keptIds.contains(existingId))
				.toList();
		if (!toDelete.isEmpty()) {
			if (toDelete.stream().anyMatch(assigned::contains)) {
				throw new BusinessRuleException("Cannot delete seats with imported tickets.");
			}
			rejectBookedSeats(toDelete, existingById, "delete");
			hall.getSeats().removeIf(seat -> toDelete.contains(seat.getId()));
			// Flush the deletes so freed labels can be reused by inserts below (unique
			// index).
			entityManager.flush();
		}

		// Every query flushes first, and a new seat has no section until the new sections are ready:
		// ask about removed sections while the layout still holds saved seats only.
		if (request.sections() != null) releaseRemovedSections(hall, request.sections(), affected);
        if (request.layoutObjects() != null && !hall.getTables().isEmpty()) {
            // Free unique table keys and dependent foreign keys before replacing sections.
            var retained = request.layoutObjects().stream()
                    .filter(item -> item.objectType() == null || item.objectType() == LayoutObjectType.TABLE)
                    .map(LayoutObjectItem::id).filter(Objects::nonNull).collect(Collectors.toSet());
            var removed = hall.getTables().stream().filter(t -> !retained.contains(t.getId())).collect(Collectors.toSet());
            if (!removed.isEmpty()) {
                if (tableGuard != null) previousTables.values().stream()
                        .filter(t -> removed.contains(t.object())).forEach(tableGuard::checkRemoval);
                for (var item : request.seats()) {
                    Seat seat = existingById.get(item.id());
                    if (seat == null || !removed.contains(seat.getTable())) continue;
                    if (item.tableKey() == null) {
                        throw new BusinessRuleException("Detach the chairs before removing their table.");
                    }
                    seat.setTable(null);
                }
                hall.getTables().removeAll(removed);
                entityManager.flush();
            }
        }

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

		// Resolve explicit section keys after both saved and new sections are available.
		Map<String, Section> sectionsByKey = Map.of();
		if (request.sections() != null) {
            Map<Long, Long> originalSectionIds = new HashMap<>();
            for (Seat seat : hall.getSeats()) {
                if (seat.getId() != null) {
                    originalSectionIds.put(seat.getId(), seat.getSection() == null ? null : seat.getSection().getId());
                }
            }
			sectionsByKey = reconcileSections(hall, request.sections(), request.stands(), seatItems);
			assignSeatsToSections(hall, seatItems, sectionsByKey);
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
            if (!reassignedSeats.isEmpty() && !bookingSeatRepository.findBookedSeatIds(reassignedSeats).isEmpty()) {
                throw new BusinessRuleException("Cannot change the section of a seat that has bookings.");
            }
		}
		seatItems.forEach((seat, item) -> {
			if (seat.getSection() == null) seat.setDraftSectionName(normalizeSectionName(item.sectionName()));
		});
		if (request.sections() == null) reconcileSurfaces(hall, request.stands(), seatItems);
		if (request.layoutObjects() != null) {
			reconcileLayoutObjects(hall, request.layoutObjects(), sectionsByKey, canvasWidth, canvasHeight);
		}
		seatItems.forEach((seat, item) -> {
            if (seat.getSection() == null) throw new BusinessRuleException("Choose a section for seat " + seat.getLabel() + ".");
            if (item.standKey() != null && !item.standKey().isEmpty() && !item.standKey().equals(seat.getStandKey()))
                throw new BusinessRuleException("Seat " + seat.getLabel() + " is on the wrong surface for its section.");
        });
        HallTables.assignChairs(hall, seatItems);
        if (request.sections() != null) HallStands.promoteLegacy(hall);
        for (VenueTable table : hall.getTables()) {
            if (table.getSection() == null || table.getSurface() == null || table.getSurface().getType() != com.eventticketing.catalog.domain.SurfaceType.FLAT)
                throw new BusinessRuleException("Choose a section on a flat surface for every table.");
        }
		HallStands.validate(hall);
        RoomBounds.validate(hall);
		HallStands.checkLivePrices(hall, affected);
		long chairlessPlaces = HallTables.validate(hall, previousTables, request.layoutObjects());
		validateAssignmentPositions(hall);
		recomputeCapacity(hall, chairlessPlaces);
		if (tableGuard != null) {
			tableGuard.check(hall, previousTables, Boolean.TRUE.equals(request.confirmTableChanges()));
		}

		// Resolve physical membership before pruning the implicit floor. Hibernate
		// must flush child FK changes before orphan removal of an existing floor.
		if (hall.getSurfaces().stream().anyMatch(s -> LayoutSurface.FLOOR.equals(s.getKey()) && s.getId() != null)) {
			entityManager.flush();
		}
		hall.reconcileFloor();
		entityManager.flush();
		return HallResponse.from(hall);
	}

	private void applyHallDesign(Hall hall, UpdateHallSeatsRequest request, Set<Long> assigned) {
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

    private boolean usesTableLayout(Event event) {
		return event.getStatus() != EventStatus.DRAFT || event.isExternalSeatTickets()
				|| !event.getTableOverrides().isEmpty() || bookingRepository.sumConfirmedQuantity(event.getId()) > 0
				|| bookingRepository.sumReservedQuantity(event.getId(), clock.instant()) > 0;
	}

	// Check the final state under the hall lock so positions can be swapped in
	// one edit. Two new sections may share a name and both still have null IDs.
	private static void validateAssignmentPositions(Hall hall) {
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

	private void rejectBookedSeats(List<Long> ids, Map<Long, Seat> existing, String action) {
		if (ids.isEmpty()) return;
		List<Long> booked = bookingSeatRepository.findBookedSeatIds(ids);
		if (booked.isEmpty()) return;
		String labels = booked.stream().map(existing::get).map(Seat::getLabel).sorted()
				.collect(Collectors.joining(", "));
		throw new BusinessRuleException("Cannot " + action + " seats that have bookings: " + labels + ".");
	}

	private static boolean reducesAdmission(SectionItem item, Integer oldCapacity) {
		return item.bookingMode() != SectionBookingMode.GENERAL_ADMISSION
				|| oldCapacity != null && item.capacity() != null && item.capacity() < oldCapacity;
	}

	private Set<Long> admissionReductions(Long hallId, List<SectionItem> items) {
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

	private void validateSections(Hall hall, UpdateHallSeatsRequest request, Set<Long> reductions, List<Long> affected) {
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
				long occupied = bookingRepository.sumConfirmedQuantityBySection(eventId, item.id())
						+ bookingRepository.sumReservedQuantityBySection(eventId, item.id(), now);
				if (capacity < occupied) {
					throw new BusinessRuleException("Section " + old.getName() + " has " + occupied
							+ " booked or held tickets for event " + eventId + ".");
				}
			}
		}
	}

	// Clearing the last surface must never allow an empty payload to erase floor inventory.
	// The usual booked-seat, ticket, and admission protection checks still apply.
	private static boolean clearsSurfaceInventory(Hall hall, UpdateHallSeatsRequest request) {
		if (!request.seats().isEmpty() || request.sections() == null || request.stands() == null) return false;
		Set<String> empty = request.stands().stream().filter(StandItem::empty).map(StandItem::key).collect(Collectors.toSet());
		if (empty.isEmpty() || hall.getSeats().stream().anyMatch(s -> !empty.contains(s.getStandKey()))) return false;
		Set<Long> retained = request.sections().stream().map(SectionItem::id).filter(Objects::nonNull).collect(Collectors.toSet());
		return hall.getSections().stream().allMatch(s -> retained.contains(s.getId()) || empty.contains(s.surfaceKey()));
	}

	private static boolean replacesWithTerraces(Hall hall, UpdateHallSeatsRequest request) {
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
		if (request.stadiumDesign() != null && BUILT_STADIUM.equals(request.architectureTemplate())) return true;
		// Splitting an existing admission surface creates new section IDs but does not
		// authorize an empty seat payload to remove unrelated chairs.
		var previous = hall.getSections().stream()
				.filter(s -> s.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION).toList();
		var previousIds = previous.stream().map(Section::getId).collect(Collectors.toSet());
		var previousSurfaces = previous.stream().map(Section::surfaceKey).filter(Objects::nonNull).collect(Collectors.toSet());
		return items.stream().anyMatch(item -> !previousSurfaces.contains(item.surfaceKey())
				&& (item.id() == null || !previousIds.contains(item.id())));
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

	/** Match editor keys against the new layout, including surfaces created in this save. */
	private void reconcileSurfaces(Hall hall, List<StandItem> stands, Map<Seat, SeatEditItem> seatItems) {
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
	private void releaseRemovedSections(Hall hall, List<SectionItem> items, List<Event> affected) {
		Set<Long> keptIds = keptSectionIds(items);
		List<Long> removedIds = hall.getSections().stream().map(Section::getId).filter(id -> !keptIds.contains(id))
				.toList();
		if (removedIds.isEmpty()) return;
		// A section with general-admission bookings represents real sales: refuse to delete it,
		// mirroring how seats with bookings are protected.
		List<Long> soldIds = bookingRepository.findBookedSectionIds(removedIds);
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

	/** Reconcile the full section list, detaching seats from removed sections before the flush. */
	private Map<String, Section> reconcileSections(Hall hall, List<SectionItem> items, List<StandItem> stands,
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
	private void assignSeatsToSections(Hall hall, Map<Seat, SeatEditItem> seatItems,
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

	// Clients still send one collection. IDs belong to the entity type that issued them.
	private record ElementId(boolean table, Long id) {}

	private void reconcileLayoutObjects(Hall hall, List<LayoutObjectItem> items, Map<String, Section> sectionsByKey,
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

	private void validateLayoutObject(LayoutObjectItem item, int canvasWidth, int canvasHeight) {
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

	private String normalizeLabel(String label) {
		if (label == null || label.isBlank()) {
			return null;
		}
		String normalized = label.trim();
		if (normalized.length() > 80) {
			throw new BusinessRuleException("Label must be 80 characters or fewer.");
		}
		return normalized;
	}

	private void recomputeCapacity(Hall hall, long chairlessPlaces) {
		long generalAdmissionCapacity = hall.getSections().stream()
				.filter(section -> section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION)
				.mapToLong(section -> section.getCapacity() == null ? 0 : section.getCapacity()).sum();
		long capacity = hall.getSeats().size() + generalAdmissionCapacity + chairlessPlaces;
		if (capacity > Integer.MAX_VALUE) {
			throw new BusinessRuleException("Combined hall capacity is too large.");
		}
		hall.setCapacity((int) capacity);
	}

	/** Explicit venue deletion. A layout-only request must never cascade to siblings. */
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public void deleteVenue(Long id) {
		Hall root = lockLayout(id);
		if (!root.isOriginalLayout()) {
			throw new BusinessRuleException("Select the hall itself to delete all layouts.");
		}
		var layouts = hallRepository.listLayouts(id).stream()
				.map(item -> layoutIn(root, item.id())).toList();
		for (Hall layout : layouts) {
			if (events.existsByHallId(layout.getId())) {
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
		Hall root = lockLayout(venueId(id));
		if (id.equals(root.getId()) && hallRepository.hasAdditionalLayouts(id)) {
			throw new BusinessRuleException("This hall still has other layouts. Remove those layouts first.");
		}
		if (root.getDefaultLayout() != null && root.getDefaultLayout().getId().equals(id)) {
			throw new BusinessRuleException("Choose a different default layout before deleting this one.");
		}
		if (events.existsByHallId(id)) {
			throw new BusinessRuleException("This layout is linked to an event and cannot be deleted.");
		}
		Hall layout = layoutIn(root, id);
		removeLayout(layout);
		if (layout.isOriginalLayout()) {
			entityManager.flush();
			entityManager.remove(layout.venue());
		}
	}

	private void removeLayout(Hall layout) {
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
		Hall root = lockLayout(venueId(sourceId));
		Hall source = layoutIn(root, sourceId);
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
		Hall layout;
		if (clone) {
			layout = HallLayoutCloner.copyOf(source);
		} else {
			layout = new Hall();
			layout.setSeated(true);
			layout.setNumberingScheme(source.getNumberingScheme());
			layout.resizeCanvas(source.getLayoutWidth(), source.getLayoutHeight());
			layout.setVenueStyle(source.getVenueStyle());
			// An empty layout has no stadium yet. Its shape is chosen in the stadium builder.
			layout.setArchitectureTemplate(BUILT_STADIUM.equals(source.getArchitectureTemplate())
					? "CUSTOM" : source.getArchitectureTemplate());
		}
		layout.setArchitecture(requireEnabledTemplate(layout.getArchitectureTemplate(), root.getHallType()));
		layout.setVenue(root.venue());
		layout.setLayoutName(name);
		hallRepository.saveAndFlush(layout);
		if (request.defaultLayout()) root.setDefaultLayout(layout);
		return layoutSummary(root.getId(), layout.getId());
	}

	@Transactional(isolation = Isolation.READ_COMMITTED)
	public HallLayoutResponse setDefaultLayout(Long id) {
		Hall root = lockLayout(venueId(id));
		Hall selected = layoutIn(root, id);
		root.setDefaultLayout(selected == root ? null : selected);
		return layoutSummary(root.getId(), id);
	}

	private HallLayoutResponse layoutSummary(Long hallId, Long id) {
		return hallRepository.listLayouts(hallId).stream().filter(item -> item.id().equals(id))
				.findFirst().orElseThrow(() -> ResourceNotFoundException.of("Layout", id));
	}

	// Caller holds the event lock first on update. A missing field on a legacy PUT
	// preserves the event's exact layout even if the venue default has since changed.
	Hall resolveEventLayout(Long hallId, Long layoutId, Hall current) {
		Hall root = lockLayout(hallId);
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

	private Hall lockLayout(Long id) {
		return hallRepository.findByIdForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Layout", id));
	}

	private Hall layoutIn(Hall root, Long id) {
		if (id.equals(root.getId())) return root;
		Hall selected = lockLayout(id);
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
	public Hall getEntity(Long id) {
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

	private void validateSeatLayout(SeatLayoutItem item, int canvasWidth, int canvasHeight) {
		validateSeatGeometry(item.layoutX(), item.layoutY(), item.layoutWidth(), item.layoutHeight(),
				item.rotationDegrees(), canvasWidth, canvasHeight);
	}

	private void validateSeatGeometry(int x, int y, int w, int h, int rot, int canvasWidth, int canvasHeight) {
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

	private String normalizeSectionName(String sectionName) {
		if (sectionName == null || sectionName.isBlank()) {
			return null;
		}
		String normalized = sectionName.trim();
		if (normalized.length() > 80) {
			throw new BusinessRuleException("Section name must be 80 characters or fewer.");
		}
		return normalized;
	}

	private void requireCompatible(ArchitectureTemplate template, HallType type) {
		if (!template.getHallTypes().contains(type)) {
			throw new BusinessRuleException("Architecture template is incompatible with this hall type. Choose a compatible template.");
		}
	}

	private ArchitectureTemplate requireEnabledTemplate(String code, HallType type) {
		ArchitectureTemplate template = hallRepository.lockTemplate(code)
				.filter(t -> t.isEnabled() && code.equals(t.getCode()) && t.getRendererVersion() == 1
						&& t.getRendererKey().matches("[a-z][a-z0-9-]{0,47}"))
				.orElseThrow(() -> new BusinessRuleException("Architecture template is unavailable. Choose another template."));
		requireCompatible(template, type);
		return template;
	}
}
