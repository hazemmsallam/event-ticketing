package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.Hall;
import com.eventticketing.catalog.domain.LayoutObject;
import com.eventticketing.catalog.domain.LayoutObjectType;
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
import com.eventticketing.catalog.dto.ShapeBox;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.SeatLayoutItem;
import com.eventticketing.catalog.dto.UpdateHallRequest;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.dto.UpdateSeatLayoutRequest;
import com.eventticketing.catalog.repository.EventPricingRepository;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallRepository;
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

	@Transactional
	public HallResponse create(CreateHallRequest request) {
		Hall hall = new Hall();
		hall.setName(request.name());
		hall.setAddress(request.address());
		hall.setSeated(request.seated());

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
			hall.setLayoutWidth(defaultLayoutWidth(16));
			hall.setLayoutHeight(defaultLayoutHeight(10));
			return;
		}

		hall.setCapacity(rows * cols);
		hall.setLayoutWidth(defaultLayoutWidth(cols));
		hall.setLayoutHeight(defaultLayoutHeight(rows));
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
				seat.setSectionName(defaultSection.getName());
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
		if (mode == SectionBookingMode.SEATED) {
			double width = hall.getLayoutWidth();
			double height = hall.getLayoutHeight();
			section.setPoints(new ArrayList<>(List.of(
					new PointItem(0, 0),
					new PointItem(width, 0),
					new PointItem(width, height),
					new PointItem(0, height))));
		}
		hall.addSection(section);
		return section;
	}

	@Transactional
	public HallResponse update(Long id, UpdateHallRequest request) {
		Hall hall = lockLayout(venueId(id));
		hall.setName(request.name());
		hall.setAddress(request.address());
		return HallResponse.from(hall);
	}

	@Transactional
	public HallResponse updateLayout(Long id, UpdateSeatLayoutRequest request) {
		Hall hall = lockLayout(id);
		if (!hall.isSeated()) {
			throw new BusinessRuleException("Only seated halls have a seat layout.");
		}

		StageOutline.validate(hall.getStagePoints(), request.layoutWidth(), request.layoutHeight());
		hall.setLayoutWidth(request.layoutWidth());
		hall.setLayoutHeight(request.layoutHeight());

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
			seat.setSectionName(normalizeSectionName(item.sectionName()));
		}
		HallStands.validate(hall);
		return HallResponse.from(hall);
	}

	/**
	 * Reconciles a seated hall against the full desired seat set: updates seats
	 * sent with an id, creates those sent without one, and deletes existing seats
	 * left out of the request. Bookings and imported tickets protect the seat
	 * identity while still allowing adjustments to its position.
	 * Recomputes rows/columns/capacity afterwards.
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
				|| (request.stands() != null && !request.stands().isEmpty())
				|| request.seats().stream().anyMatch(item -> item.standKey() != null && !item.standKey().isEmpty())
				|| hallRepository.countTables(id) > 0;
		var affected = lockEvents ? events.findByHallForUpdate(id) : List.<Event>of();
		Hall hall = hallRepository.findByIdForUpdate(id)
				.orElseThrow(() -> ResourceNotFoundException.of("Hall", id));
		Set<Long> assigned = ticketStock.protectedSeatIds(id);
		if (!hall.isSeated()) {
			throw new BusinessRuleException("Only seated halls have a seat layout.");
		}
		var previousTables = HallTables.snapshot(hall);
		// Read occupancy before mutating managed objects. A later query could auto-flush
		// a table deletion while overrides or imported table passes still reference it.
		boolean hasTables = submitsTables || !previousTables.isEmpty()
				|| hall.getLayoutObjects().stream().anyMatch(o -> o.getObjectType() == LayoutObjectType.TABLE);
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
		if (request.seats().isEmpty() && !hall.getSeats().isEmpty() && !replacesWithTerraces(hall, request.sections())
				&& !HallTables.explicitChairlessTable(request.layoutObjects(), previousTables)) {
			throw new BusinessRuleException("An empty layout cannot replace existing seats.");
		}
		if (request.seats().isEmpty() && request.sections() != null
				&& request.sections().stream().noneMatch(item -> item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION)
				&& hall.getSections().stream().anyMatch(section -> TieredSeating.isTerrace(section.getTiering()))) {
			throw new BusinessRuleException("An empty layout cannot replace existing terraces.");
		}

		int canvasWidth = request.layoutWidth();
		int canvasHeight = request.layoutHeight();
		List<PointItem> stage = request.stagePoints() == null ? hall.getStagePoints() : request.stagePoints();
		StageOutline.validate(stage, canvasWidth, canvasHeight);
		if (request.stands() != null) {
			hall.setStands(new ArrayList<>(request.stands()));
		}
		if (request.venueStyle() != null) {
			hall.setVenueStyle(request.venueStyle());
		}
		if (request.stagePoints() != null) {
			hall.setStagePoints(stage.isEmpty() ? null : new ArrayList<>(stage));
		}
		hall.setLayoutWidth(canvasWidth);
		hall.setLayoutHeight(canvasHeight);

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

		// Reversing a numbered row can exchange labels between two saved seats.
		// Free reused labels first, without changing seat IDs or ticket links.
		releaseReusedSeatLabels(request.seats(), existingById, labels);

		// Apply updates and creates.
		Map<Seat, String> seatSectionKeys = new LinkedHashMap<>();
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
			if (item.tableKey() != null) {
				seat.setTableKey(item.tableKey().isEmpty() ? null : item.tableKey());
			}
			if (item.standKey() != null) {
				seat.setStandKey(item.standKey().isEmpty() ? null : item.standKey());
			}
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
			seat.setSectionName(normalizeSectionName(item.sectionName()));
			seatSectionKeys.put(seat, item.sectionKey());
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
			sectionsByKey = reconcileSections(hall, request.sections());
			assignSeatsToSections(hall, seatSectionKeys, sectionsByKey);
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
		if (request.layoutObjects() != null) {
			reconcileLayoutObjects(hall, request.layoutObjects(), sectionsByKey, canvasWidth, canvasHeight);
		}
		HallStands.validate(hall);
		HallStands.checkLivePrices(hall, affected);
		long chairlessPlaces = HallTables.validate(hall, previousTables, request.layoutObjects());
		validateAssignmentPositions(hall);
		recomputeGridStats(hall, chairlessPlaces);
		if (tableGuard != null) {
			tableGuard.check(hall, previousTables, Boolean.TRUE.equals(request.confirmTableChanges()));
		}
		if (hasTables) affected.forEach(event -> event.setMaxCapacity(hall.getCapacity()));

		// Flush so newly created seats/objects/sections receive their IDs before
		// mapping to response.
		entityManager.flush();
		return HallResponse.from(hall);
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
		return item.bookingMode() == SectionBookingMode.SEATED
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
			TieredSeating.validate(item.bookingMode(), item.tiering());
			if (TieredSeating.isTerrace(item.tiering())) {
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
			int capacity = item.bookingMode() == SectionBookingMode.SEATED ? 0 : item.capacity();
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

	private static boolean replacesWithTerraces(Hall hall, List<SectionItem> items) {
		if (items == null || items.isEmpty() || items.stream().anyMatch(item -> !TieredSeating.isTerrace(item.tiering()))) {
			return false;
		}
		// Merely resubmitting existing GA bands with the seated sections missing
		// is insufficient evidence that every chair should be removed.
		var previous = hall.getSections().stream().filter(s -> TieredSeating.isTerrace(s.getTiering()))
				.map(Section::getId).collect(Collectors.toSet());
		return items.stream().anyMatch(item -> item.id() == null || !previous.contains(item.id()));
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

	/**
	 * Reconciles the hall's sections against the full desired set. Deleting a
	 * section detaches its seats (they simply become unassigned) but never touches
	 * bookings — sections are catalog data.
	 */
	private Map<String, Section> reconcileSections(Hall hall, List<SectionItem> items) {
		Map<String, Section> sectionsByKey = new HashMap<>();
		Map<Long, Section> existingById = hall.getSections().stream()
				.collect(Collectors.toMap(Section::getId, Function.identity()));

		Set<Long> keptIds = items.stream().map(SectionItem::id).filter(Objects::nonNull).collect(Collectors.toSet());
		// Everything that references a section must be resolved before it can be deleted, or the
		// FKs (seat.section_id, event_pricing.section_id, booking.section_id) reject the delete.
		List<Long> removedIds = hall.getSections().stream().map(Section::getId).filter(id -> !keptIds.contains(id))
				.toList();
		if (!removedIds.isEmpty()) {
			// A section with general-admission bookings represents real sales: refuse to delete it,
			// mirroring how seats with bookings are protected.
			List<Long> soldIds = bookingRepository.findBookedSectionIds(removedIds);
			if (!soldIds.isEmpty()) {
				String names = hall.getSections().stream().filter(s -> soldIds.contains(s.getId()))
						.map(Section::getName).collect(Collectors.joining(", "));
				throw new BusinessRuleException("Cannot delete sections that have bookings: " + names + ".");
			}
			// Seats survive their section (they just become unassigned); price lines do not — a
			// price for a section that no longer exists is meaningless.
			for (Seat seat : hall.getSeats()) {
				if (seat.getSection() != null && removedIds.contains(seat.getSection().getId())) {
					seat.setSection(null);
				}
			}
			// Rebind tables below. A retained table without a valid new section fails validation.
			for (LayoutObject obj : hall.getLayoutObjects()) {
				if (obj.getSection() != null && removedIds.contains(obj.getSection().getId())) {
					obj.setSection(null);
				}
			}
			eventPricingRepository.deleteBySectionIdIn(removedIds);
			eventPricingRepository.flush();
		}
		hall.getSections().removeIf(s -> !keptIds.contains(s.getId()));

		for (SectionItem item : items) {
			Section section;
			if (item.id() != null) {
				section = existingById.get(item.id());
			} else {
				section = new Section();
				hall.addSection(section);
			}
			section.setName(item.name().trim());
			section.setBookingMode(item.bookingMode());
			section.setCapacity(item.bookingMode() == SectionBookingMode.GENERAL_ADMISSION ? item.capacity() : null);
			section.setShapeKind(item.shapeKind());
			section.setColor(item.color());
			section.setTiering(TieredSeating.reconcile(item.bookingMode(), section.getTiering(), item.tiering()));
			if (item.serviceFeePerTicket() != null) {
				section.setServiceFeePerTicket(item.serviceFeePerTicket());
			}
			section.setPoints(new ArrayList<>(resolveSectionPoints(item)));
			if (item.clientKey() != null && (item.clientKey().isBlank()
					|| sectionsByKey.putIfAbsent(item.clientKey(), section) != null)) {
				throw new BusinessRuleException("Section keys must be nonblank and unique.");
			}
		}
        var sections = hall.getSections();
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
	private void assignSeatsToSections(Hall hall, Map<Seat, String> seatSectionKeys,
			Map<String, Section> sectionsByKey) {
		List<Section> seated = hall.getSections().stream().filter(s -> s.getBookingMode() == SectionBookingMode.SEATED)
				.toList();
		// Keyed positionally (new sections have no id yet).
		List<List<PointItem>> polygons = seated.stream().map(Section::getPoints).toList();

		for (Seat seat : hall.getSeats()) {
			Integer lx = seat.getLayoutX(), ly = seat.getLayoutY();
			Integer lw = seat.getLayoutWidth(), lh = seat.getLayoutHeight();
			if (lx == null || ly == null || lw == null || lh == null) {
				seat.setSection(null);
				continue;
			}
			double cx = lx + lw / 2.0;
			double cy = ly + lh / 2.0;
			String sectionKey = seatSectionKeys.get(seat);
			if (sectionKey != null) {
				Section section = sectionKey.isEmpty() ? null : sectionsByKey.get(sectionKey);
				if (!sectionKey.isEmpty() && (section == null || section.getBookingMode() != SectionBookingMode.SEATED)) {
					throw new BusinessRuleException("Seat " + seat.getLabel() + " must reference a seated section in this hall.");
				}
				// Stand geometry is checked separately, including seats saved by older editors.
				if (section != null && seat.getStandKey() == null
						&& !SectionGeometry.containsSeat(section.getPoints(), lx, ly, lw, lh, seat.getRotationDegrees())) {
					throw new BusinessRuleException("Seat " + seat.getLabel() + " is outside section " + section.getName() + ".");
				}
				seat.setSection(section);
				seat.setSectionName(section == null ? null : section.getName());
				continue;
			}
			// Sales zones on a stand have no boundary to infer from. Keep the existing reference.
			if (seat.getStandKey() != null) continue;
			Section match = null;
			double matchArea = Double.POSITIVE_INFINITY;
			for (int i = 0; i < seated.size(); i++) {
				if (SectionGeometry.contains(polygons.get(i), cx, cy)) {
					double area = SectionGeometry.area(polygons.get(i));
					if (area < matchArea) {
						match = seated.get(i);
						matchArea = area;
					}
				}
			}
			seat.setSection(match);
			seat.setSectionName(match == null ? null : match.getName());
		}
	}

	/** Full desired set. Validate table identities and membership before the final flush. */
	private void reconcileLayoutObjects(Hall hall, List<LayoutObjectItem> items, Map<String, Section> sectionsByKey,
			int canvasWidth, int canvasHeight) {
		Map<Long, LayoutObject> existingById = hall.getLayoutObjects().stream()
				.collect(Collectors.toMap(LayoutObject::getId, Function.identity()));

		// Validate the whole request before mutating anything.
		Set<Long> keptIds = new HashSet<>();
		for (LayoutObjectItem item : items) {
			if (item.id() != null && !existingById.containsKey(item.id())) {
				throw ResourceNotFoundException.of("LayoutObject", item.id());
			}
			if (item.id() != null && !keptIds.add(item.id())) {
				throw new BusinessRuleException("Duplicate layout object ID.");
			}
			validateLayoutObject(item, canvasWidth, canvasHeight);
		}

		hall.getLayoutObjects().removeIf(obj -> !keptIds.contains(obj.getId()));

		for (LayoutObjectItem item : items) {
			LayoutObject obj;
			if (item.id() != null) {
				obj = existingById.get(item.id());
			} else {
				obj = new LayoutObject();
				hall.addLayoutObject(obj);
			}
			LayoutObjectType objectType = item.objectType() != null
					? item.objectType()
					: LayoutObjectType.TABLE;
			obj.setObjectType(objectType);
			obj.setLabel(normalizeLabel(item.label()));
			obj.setLayoutX(item.layoutX());
			obj.setLayoutY(item.layoutY());
			obj.setLayoutZ(item.layoutZ());
			obj.setShape(item.shape());
			obj.setRotationDegrees(item.rotationDegrees());
			obj.setLayoutWidth(item.layoutWidth());
			obj.setLayoutDepth(item.layoutDepth());
			obj.setObjectHeight(item.objectHeight());
			HallTables.configure(obj, item, sectionsByKey);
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

	private void recomputeGridStats(Hall hall, long chairlessPlaces) {
		int rows = 0;
		int cols = 0;
		for (Seat seat : hall.getSeats()) {
			rows = Math.max(rows, seat.getRowIndex());
			cols = Math.max(cols, seat.getSeatNumber());
		}

		long generalAdmissionCapacity = hall.getSections().stream()
				.filter(section -> section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION)
				.mapToLong(section -> section.getCapacity() == null ? 0 : section.getCapacity()).sum();
		long capacity = hall.getSeats().size() + generalAdmissionCapacity + chairlessPlaces;
		if (capacity > Integer.MAX_VALUE) {
			throw new BusinessRuleException("Combined hall capacity is too large.");
		}
		hall.setCapacity((int) capacity);
	}

	@Transactional
	public void delete(Long id) {
		Hall root = lockLayout(venueId(id));
		if (id.equals(root.getId()) && hallRepository.existsByLayoutParentId(id)) {
			throw new BusinessRuleException("This hall still has other layouts. Remove those layouts first.");
		}
		if (root.getDefaultLayout() != null && root.getDefaultLayout().getId().equals(id)) {
			throw new BusinessRuleException("Choose a different default layout before deleting this one.");
		}
		if (events.existsByHallId(id)) {
			throw new BusinessRuleException("This layout is linked to an event and cannot be deleted.");
		}
		hallRepository.delete(layoutIn(root, id));
	}

	@Transactional(readOnly = true)
	public List<HallSummaryResponse> list() {
		return hallRepository.findVenues().stream().map(Hall::preferredLayout).map(HallSummaryResponse::from).toList();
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
			layout.setLayoutWidth(source.getLayoutWidth());
			layout.setLayoutHeight(source.getLayoutHeight());
			layout.setVenueStyle(source.getVenueStyle());
		}
		layout.setLayoutParent(root);
		layout.setLayoutName(name);
		layout.setName(root.getName());
		layout.setAddress(root.getAddress());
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
		if (root.getLayoutParent() != null) {
			throw new BusinessRuleException("Select the venue as hallId and its layout as layoutId.");
		}
		if (layoutId == null) {
			layoutId = current != null && venueId(current.getId()).equals(hallId)
					? current.getId() : root.preferredLayout().getId();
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
}
