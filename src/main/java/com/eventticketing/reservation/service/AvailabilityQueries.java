package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SeatMapObject;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.SeatIdentity;
import com.eventticketing.catalog.repository.SeatRepository;
import com.eventticketing.catalog.service.TablePlan;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.domain.BookingSeat;
import com.eventticketing.reservation.domain.BookingSeatStatus;
import com.eventticketing.reservation.domain.BookingTable;
import com.eventticketing.reservation.domain.SeatAvailabilityStatus;
import com.eventticketing.reservation.dto.EventAvailabilityResponse;
import com.eventticketing.reservation.dto.EventSeatMapResponse;
import com.eventticketing.reservation.dto.SeatAvailabilityResponse;
import com.eventticketing.reservation.dto.SectionAvailabilityResponse;
import com.eventticketing.reservation.dto.TableAvailability;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import com.eventticketing.reservation.repository.SeatTicketStockRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** One classification pass for all views. Called inside the facade's read transaction. */
@lombok.RequiredArgsConstructor
final class AvailabilityQueries {
    enum View { FULL, PRICES, OCCUPANCY }

    private static final List<BookingSeatStatus> ACTIVE_SEAT_STATUSES =
            List.of(BookingSeatStatus.HELD, BookingSeatStatus.BOOKED);

    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final SeatTicketStockRepository ticketStock;
    private final ReservationProperties properties;
    private final Clock clock;

    EventSeatMapResponse map(Long eventId, Instant now, View view) {
        boolean occupancy = view == View.OCCUPANCY;
        boolean includeGeometry = view != View.PRICES;
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> ResourceNotFoundException.of("Event", eventId));
        HallLayout hall = event.getLayout();
        boolean closed = !occupancy && !event.openForBookingAt(now);

        var prices = new java.util.HashMap<Long, BigDecimal>();
        for (var price : event.getPricing()) {
            if (price.getSection() != null) prices.putIfAbsent(price.getSection().getId(), price.getPrice());
        }
        // The stadium summary needs only seat and section IDs. Whole tables still
        // require physical membership, resolved by TablePlan independently of the drawing.
        var seats = includeGeometry ? seatRepository.findByLayoutIdOrderByRowIndexAscSeatNumberAsc(hall.getId())
                : List.<Seat>of();
        var ids = includeGeometry ? List.<SeatIdentity>of() : seatRepository.findIdentities(hall.getId());
        int totalSeats = includeGeometry ? seats.size() : ids.size();
        Map<Long, SeatAvailabilityStatus> statusBySeat = activeSeatStatuses(bookingSeatRepository, eventId, now);
        Set<Long> stocked = stockedSeats(event);
        TablePlan plan = new TablePlan(event);
        var tables = tableAvailability(event, plan, now, stocked, statusBySeat, occupancy || closed);
        var byTable = tables.stream().collect(Collectors.toMap(t -> t.offer().tableId(), Function.identity()));

        List<SeatAvailabilityResponse> items = includeGeometry ? new ArrayList<>(totalSeats) : null;
        // Per-section seated tallies, keyed by section id, for deriving section availability.
        Map<Long, long[]> seatedTally = new java.util.HashMap<>(); // [available, reserved, booked, unassigned]
        long available = 0;
        long reserved = 0;
        long booked = 0;
        long missing = 0;
        for (int i = 0; i < totalSeats; i++) {
            Seat seat = includeGeometry ? seats.get(i) : null;
            Long seatId = includeGeometry ? seat.getId() : ids.get(i).seatId();
            SeatAvailabilityStatus status =
                    statusBySeat.getOrDefault(seatId, SeatAvailabilityStatus.AVAILABLE);
            Long sectionId = !includeGeometry ? ids.get(i).sectionId()
                    : seat.getSection() == null ? null : seat.getSection().getId();
            long[] tally = sectionId == null ? null
                    : seatedTally.computeIfAbsent(sectionId, k -> new long[5]);
            var owner = plan.owner(seatId);
            boolean ticketMissing = owner == null ? event.isExternalSeatTickets() && !stocked.contains(seatId)
                    : byTable.get(owner.tableId()).ticketMissing();
            if (owner != null) {
                // Exclude bundled chairs from individual pricing and disable them for old clients.
                status = byTable.get(owner.tableId()).status();
                if (ticketMissing) missing++;
                else switch (status) {
                    case BOOKED -> booked++;
                    case RESERVED -> reserved++;
                    case AVAILABLE -> {
                        available++; // Physical chair totals include tables, individual section counters do not.
                        status = SeatAvailabilityStatus.RESERVED;
                    }
                }
            } else if (event.getBlockedSeatIds().contains(seatId) && status == SeatAvailabilityStatus.AVAILABLE) {
                // Compatibility: deployed clients only disable RESERVED and BOOKED.
                status = SeatAvailabilityStatus.RESERVED;
                if (tally != null) tally[4]++;
            } else if (ticketMissing) {
                // Older clients treat unknown statuses as AVAILABLE. Keep these seats disabled
                // without inflating the counts of actual holds or sales.
                status = SeatAvailabilityStatus.RESERVED;
                missing++;
                if (tally != null) tally[3]++;
            } else switch (status) {
                case AVAILABLE -> { available++; if (tally != null) tally[0]++; }
                case RESERVED -> { reserved++; if (tally != null) tally[1]++; }
                case BOOKED -> { booked++; if (tally != null) tally[2]++; }
            }
            // Old clients only understand AVAILABLE, RESERVED and BOOKED. Disable closed
            // inventory without counting empty seats as real holds in the report.
            if (closed && status == SeatAvailabilityStatus.AVAILABLE) status = SeatAvailabilityStatus.RESERVED;
            if (includeGeometry) items.add(new SeatAvailabilityResponse(
                    seatId, seat.getLabel(), seat.getRowLabel(), seat.getRowIndex(),
                    seat.getSeatNumber(), seat.getLayoutX(), seat.getLayoutY(),
                    seat.getRotationDegrees(), seat.getLayoutWidth(), seat.getLayoutHeight(),
                    seat.getSection() == null ? null : seat.getSection().getName(), sectionId,
                    owner == null ? prices.get(sectionId) : null, status, ticketMissing, event.getBlockedSeatIds().contains(seatId)));
        }

        List<SeatMapObject> layoutObjects = !includeGeometry ? null : SeatMapObject.forHall(hall, event.isSeatMap3d() || event.isAllowViewSwitch(), event.effectiveAppearance());

        List<SectionAvailabilityResponse> sections = hall.getSections().stream().filter(Section::sellable)
                .map(section -> sectionAvailability(event, section, prices.get(section.getId()), seatedTally, now, closed))
                .toList();

        if (closed) {
            available = 0;
            tables = tables.stream().map(t -> t.status() == SeatAvailabilityStatus.AVAILABLE
                    ? new TableAvailability(t.offer(), SeatAvailabilityStatus.RESERVED, t.ticketMissing())
                    : t).toList();
        }

        return new EventSeatMapResponse(eventId, hall.venue().getId(), hall.venue().getName(), hall.isSeated(),
                hall.getLayoutWidth(), hall.getLayoutHeight(), totalSeats, available, reserved, booked,
                items, layoutObjects, sections, hall.getStagePoints(), properties.limitFor(event),
                event.isSeatMap3d(), hall.legacyVenueStyle(), missing, tables,
                hall.getHallType(), hall.getArchitectureTemplate(), event.effectiveAppearance(),
                hall.rendererKey(), hall.rendererVersion(), event.isAllowViewSwitch());
    }

    private List<TableAvailability> tableAvailability(Event event, TablePlan plan, Instant now,
                                                       Set<Long> stocked, Map<Long, SeatAvailabilityStatus> seats,
                                                       boolean physicalOnly) {
        var offers = plan.whole();
        if (offers.isEmpty()) return List.of();
        var taken = bookingRepository.activeTables(event.getId(), now).stream()
                .collect(Collectors.toMap(BookingTable::getTableId, BookingTable::getStatus));
        var passes = event.isExternalSeatTickets() ? ticketStock.assignedTableIds(event.getId()) : Set.<Long>of();
        return offers.stream().map(offer -> {
            boolean missing = event.isExternalSeatTickets() && (offer.singlePass()
                    ? !passes.contains(offer.tableId()) : !stocked.containsAll(offer.seatIds()));
            var active = taken.get(offer.tableId());
            boolean closed = !physicalOnly && offer.price() == null;
            boolean takenOrBlocked = active != null || missing || closed || !java.util.Collections.disjoint(offer.seatIds(), event.getBlockedSeatIds())
                    || offer.seatIds().stream().anyMatch(seats::containsKey);
            var status = active == BookingSeatStatus.BOOKED ? SeatAvailabilityStatus.BOOKED
                    : takenOrBlocked ? SeatAvailabilityStatus.RESERVED : SeatAvailabilityStatus.AVAILABLE;
            return new TableAvailability(offer, status, missing);
        }).toList();
    }

    private SectionAvailabilityResponse sectionAvailability(Event event, Section section, BigDecimal price,
                                                            Map<Long, long[]> seatedTally, Instant now, boolean closed) {
        List<PointItem> points = section.getPoints();
        if (section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION) {
            int capacity = section.getCapacity() != null ? section.getCapacity() : 0;
            long confirmed = bookingRepository.sumConfirmedQuantityBySection(event.getId(), section.getId());
            long held = bookingRepository.sumReservedQuantityBySection(event.getId(), section.getId(), now);
            long free = closed ? 0 : Math.max(0, capacity - (confirmed + held));
            return new SectionAvailabilityResponse(section.getId(), section.getName(),
                    section.getBookingMode(), price, serviceFee(section), capacity, free, held,
                    confirmed, section.getShapeKind(), points, section.getColor(), 0, 0);
        }
        long[] tally = seatedTally.getOrDefault(section.getId(), new long[5]);
        int capacity = (int) (tally[0] + tally[1] + tally[2] + tally[3] + tally[4]);
        return new SectionAvailabilityResponse(section.getId(), section.getName(),
                section.getBookingMode(), price, serviceFee(section), capacity, closed ? 0 : tally[0], tally[1],
                tally[2], section.getShapeKind(), points, section.getColor(), tally[3], tally[4]);
    }

    static Map<Long, SeatAvailabilityStatus> activeSeatStatuses(BookingSeatRepository bookingSeatRepository, Long eventId, Instant now) {
        Map<Long, SeatAvailabilityStatus> statusBySeat = new java.util.HashMap<>();
        List<BookingSeat> active = bookingSeatRepository.findActiveForEvent(eventId, ACTIVE_SEAT_STATUSES);
        for (BookingSeat bs : active) {
            Long seatId = bs.getSeat().getId();
            if (bs.getStatus() == BookingSeatStatus.BOOKED) {
                statusBySeat.put(seatId, SeatAvailabilityStatus.BOOKED);
            } else if (!bs.getBooking().isExpired(now)) {
                // A booked seat always wins over a (theoretical) concurrent hold.
                statusBySeat.putIfAbsent(seatId, SeatAvailabilityStatus.RESERVED);
            }
        }
        return statusBySeat;
    }

    EventAvailabilityResponse getAvailability(Long eventId) {
        Instant now = clock.instant();
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> ResourceNotFoundException.of("Event", eventId));
        if (event.getLayout().isSeated()) {
            throw new BusinessRuleException(
                    "This event is seated; use the seat-map endpoint instead.");
        }
        long confirmed = bookingRepository.sumConfirmedQuantity(eventId);
        long reserved = bookingRepository.sumReservedQuantity(eventId, now);
        int capacity = event.getLayout().getCapacity();
        long available = event.openForBookingAt(now) ? Math.max(0, capacity - (confirmed + reserved)) : 0;
        boolean soldOut = capacity - confirmed <= 0;
        return new EventAvailabilityResponse(eventId, false, capacity,
                confirmed, reserved, available, soldOut, generalAdmissionPrice(event));
    }

    // ------------------------------------------------------------------ helpers

    private Set<Long> stockedSeats(Event event) {
        return event.isExternalSeatTickets() ? ticketStock.assignedSeatIds(event.getId()) : Set.of();
    }

    private BigDecimal serviceFee(Section section) {
        return BookingPricing.serviceFee(section);
    }

    private BigDecimal resolveSectionPrice(Event event, Section section) {
        return BookingPricing.resolveSectionPrice(event, section);
    }

    private BigDecimal generalAdmissionPrice(Event event) {
        return event.getLayout().getSections().stream()
                .filter(section -> section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION)
                .map(section -> resolveSectionPrice(event, section))
                .filter(price -> price != null)
                .findFirst()
                .orElse(null);
    }
}
