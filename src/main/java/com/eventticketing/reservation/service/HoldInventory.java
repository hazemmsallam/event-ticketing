package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.TableOffer;
import com.eventticketing.catalog.repository.SeatRepository;
import com.eventticketing.catalog.service.TablePlan;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.domain.BookingSeatStatus;
import com.eventticketing.reservation.dto.CreateBookingRequest;
import com.eventticketing.reservation.dto.GeneralAdmissionSelection;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import lombok.RequiredArgsConstructor;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Validate selections and allocate seats while the caller holds the event lock. */
@RequiredArgsConstructor
final class HoldInventory {
    private static final List<BookingSeatStatus> ACTIVE_SEAT_STATUSES =
            List.of(BookingSeatStatus.HELD, BookingSeatStatus.BOOKED);

    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final SeatRepository seatRepository;
    private final TicketStock ticketStock;
    private final ReservationProperties properties;

    /** The set includes physical locks for every chair, whether or not it gets its own barcode. */
    record Selection(Set<Long> seatIds, Map<Long, Integer> gaQuantities,
                     TablePlan plan, List<TableOffer> tables) {}

    Map<Long, Integer> automaticQuantities(CreateBookingRequest request) {
        var requested = request.seatedSections() == null
                ? List.<CreateBookingRequest.SeatedSection>of() : request.seatedSections();
        if (!requested.isEmpty() && request.seatIds() != null && !request.seatIds().isEmpty()) {
            throw new BusinessRuleException("Choose explicit seats or automatic assignment, not both.");
        }
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        for (var item : requested) {
            if (item == null || item.sectionId() == null || item.quantity() == null || item.quantity() < 1
                    || quantities.putIfAbsent(item.sectionId(), item.quantity()) != null) {
                throw new BusinessRuleException("Each seated section needs one positive quantity.");
            }
        }
        return quantities;
    }

    Selection normalizeSelection(Event event, List<Long> seatIds,
                                 List<GeneralAdmissionSelection> generalAdmission,
                                 List<Long> tableIds, long automatic) {
        List<Long> requestedSeats = seatIds == null ? List.of() : seatIds;
        Set<Long> seats = new LinkedHashSet<>(requestedSeats);
        if (seats.contains(null) || seats.size() != requestedSeats.size()) {
            throw new BusinessRuleException("Seat ids must be non-null and unique.");
        }

        Map<Long, Integer> gaQuantities = new LinkedHashMap<>();
        long total = seats.size() + automatic;
        var plan = new TablePlan(event);
        var tables = plan.select(tableIds);
        if (seats.stream().anyMatch(id -> !plan.individual(id))) {
            throw new BusinessRuleException("Select the entire table instead of its individual chairs.");
        }
        for (var table : tables) {
            total += table.guestCapacity();
            seats.addAll(table.seatIds());
        }
        for (GeneralAdmissionSelection item : generalAdmission == null
                ? List.<GeneralAdmissionSelection>of() : generalAdmission) {
            if (item == null || item.sectionId() == null) {
                throw new BusinessRuleException("Each general-admission selection needs a sectionId.");
            }
            if (item.quantity() == null || item.quantity() < 1) {
                throw new BusinessRuleException("General-admission quantity must be at least 1.");
            }
            if (gaQuantities.put(item.sectionId(), item.quantity()) != null) {
                throw new BusinessRuleException("Each general-admission section may appear only once.");
            }
            total += item.quantity();
        }

        int max = properties.limitFor(event);
        if (total < 1 || total > max) {
            throw new BusinessRuleException("Select between 1 and " + max
                    + " tickets in total (including guests at whole tables).");
        }
        return new Selection(seats, gaQuantities, plan, tables);
    }

    void assignSeats(Event event, Selection selection, Map<Long, Integer> quantities, Instant now) {
        var occupied = AvailabilityQueries.activeSeatStatuses(bookingSeatRepository, event.getId(), now).keySet();
        var stocked = ticketStock.stockedSeats(event);
        var tables = SeatOrder.tables(event.getLayout().getTables());
        java.util.function.Predicate<Seat> available = s -> selection.plan().individual(s.getId())
                && !occupied.contains(s.getId()) && !event.getBlockedSeatIds().contains(s.getId())
                && (!event.isExternalSeatTickets() || stocked.contains(s.getId()));
        var layoutSeats = seatRepository.findByLayoutIdOrderByRowIndexAscSeatNumberAsc(event.getLayout().getId());
        var candidates = layoutSeats.stream().filter(s -> s.getSection() != null
                        && s.getSection().getBookingMode() == SectionBookingMode.SEATED
                        && quantities.containsKey(s.getSection().getId()))
                .collect(Collectors.groupingBy(s -> s.getSection().getId()));
        // Order a stand once with all its price zones present. Other sales sections
        // interrupt contiguous runs just like occupied seats, even on tight curves.
        var byStand = layoutSeats.stream().filter(s -> s.getStandKey() != null)
                .collect(Collectors.groupingBy(Seat::getStandKey));
        Map<String, List<SeatOrder.Block>> standBlocks = new LinkedHashMap<>();
        for (var entry : quantities.entrySet()) {
            var section = event.getLayout().getSections().stream()
                    .filter(s -> s.getId().equals(entry.getKey()) && s.getBookingMode() == SectionBookingMode.SEATED)
                    .findFirst().orElseThrow(() -> new BusinessRuleException("Invalid seated section."));
            var members = candidates.getOrDefault(entry.getKey(), List.of());
            long free = members.stream().filter(available).count();
            if (free < entry.getValue()) {
                throw new ConflictException("Only " + free + " seats remain in " + section.getName() + ".");
            }
            var blocks = SeatOrder.blocks(members.stream().filter(s -> s.getStandKey() == null).toList(), tables);
            members.stream().map(Seat::getStandKey).filter(java.util.Objects::nonNull).distinct()
                    .forEach(key -> blocks.addAll(standBlocks.computeIfAbsent(key,
                            k -> SeatOrder.blocks(byStand.get(k), List.of()))));
            var pick = SeatAllocator.choose(blocks, s -> s.getSection() != null
                    && entry.getKey().equals(s.getSection().getId()) && available.test(s), entry.getValue());
            for (Seat seat : pick.seats()) {
                selection.seatIds().add(seat.getId());
            }
        }
    }

    /** Loads the seats, sorted by id, and checks each is a bookable seat of this event's hall. */
    List<Seat> resolveSeats(Event event, Set<Long> seatIds) {
        if (seatIds.isEmpty()) {
            return List.of();
        }
        List<Seat> seats = sortedById(seatRepository.findAllById(seatIds));
        if (seats.size() != seatIds.size()) {
            throw new ResourceNotFoundException("One or more requested seats do not exist.");
        }
        for (Seat seat : seats) {
            if (!seat.getLayout().getId().equals(event.getLayout().getId())) {
                throw new BusinessRuleException(
                        "Seat " + seat.getLabel() + " does not belong to this event's hall.");
            }
            if (seat.getSection() == null || seat.getSection().getBookingMode() != SectionBookingMode.SEATED) {
                throw new BusinessRuleException("Seat " + seat.getLabel() + " must belong to a seated section.");
            }
        }
        return seats;
    }

    /**
     * Pre-check for a friendly error; the DB unique index is the real guard against races.
     * Seats already held by {@code ownBookingId} (when editing) do not count as taken.
     */
    void requireAvailable(Event event, Selection selection, Set<Long> seatIds,
                          Long ownBookingId, Instant now) {
        if (!selection.tables().isEmpty()) {
            var ids = selection.tables().stream().map(TableOffer::tableId).collect(Collectors.toSet());
            if (bookingRepository.activeTables(event.getId(), now).stream()
                    .anyMatch(line -> ids.contains(line.getTableId())
                            && !line.getBooking().getId().equals(ownBookingId))) {
                throw new ConflictException("A selected table has already been taken.");
            }
            ticketStock.requireTableStock(event, selection.tables().stream().filter(TableOffer::singlePass)
                    .map(TableOffer::tableId).collect(Collectors.toSet()));
        }
        if (seatIds.isEmpty()) return;
        if (!java.util.Collections.disjoint(event.getBlockedSeatIds(), seatIds))
            throw new ConflictException("Selected seats are unavailable for this event.");
        ticketStock.requireStock(event, seatIds.stream().filter(id -> {
            TableOffer owner = selection.plan().owner(id);
            return owner == null || !owner.singlePass();
        }).collect(Collectors.toSet()));
        String taken = bookingSeatRepository.findForSeats(event.getId(), seatIds, ACTIVE_SEAT_STATUSES).stream()
                .filter(bs -> ownBookingId == null || !ownBookingId.equals(bs.getBooking().getId()))
                .map(bs -> bs.getSeat().getLabel())
                .distinct()
                .collect(Collectors.joining(", "));
        if (!taken.isEmpty()) {
            throw new ConflictException("These seats are already reserved or booked: " + taken + ".");
        }
    }

    /** Resolves GA sections against the event's own hall, so a foreign section id is rejected. */
    Map<Long, Section> resolveGaSections(Event event, Set<Long> sectionIds) {
        Map<Long, Section> hallSections = event.getLayout().getSections().stream()
                .collect(Collectors.toMap(Section::getId, Function.identity()));
        Map<Long, Section> resolved = new LinkedHashMap<>();
        for (Long sectionId : sectionIds) {
            Section section = hallSections.get(sectionId);
            if (section == null) {
                throw new BusinessRuleException(
                        "Section " + sectionId + " does not belong to this event's hall.");
            }
            if (section.getBookingMode() != SectionBookingMode.GENERAL_ADMISSION) {
                throw new BusinessRuleException(
                        "Section '" + section.getName() + "' is seated; select individual seats instead.");
            }
            if (section.getCapacity() == null || section.getCapacity() < 1) {
                throw new BusinessRuleException(
                        "Section '" + section.getName() + "' has no configured capacity.");
            }
            resolved.put(sectionId, section);
        }
        return resolved;
    }

    /**
     * Checks that {@code requested} tickets fit in this event's section. {@code heldByThisBooking}
     * is what the booking being edited already holds there; it is part of the occupied count, so
     * it is given back before comparing.
     */
    void requireGaCapacity(Event event, Section section, int requested, int heldByThisBooking,
                           Instant now) {
        long occupied = bookingRepository.sumConfirmedQuantityBySection(event.getId(), section.getId())
                + bookingRepository.sumReservedQuantityBySection(event.getId(), section.getId(), now)
                - heldByThisBooking;
        long available = section.getCapacity() - occupied;
        if (requested > available) {
            throw new ConflictException("Not enough capacity in '" + section.getName()
                    + "': only " + Math.max(available, 0) + " left.");
        }
    }

    /**
     * Orders seats by id so every transaction inserts its holds in the same sequence. Two requests
     * for overlapping seat sets would otherwise take index locks in opposite orders and deadlock;
     * a global ordering makes one of them simply wait, then lose cleanly on the unique index.
     */
    private List<Seat> sortedById(List<Seat> seats) {
        return seats.stream()
                .sorted(java.util.Comparator.comparing(Seat::getId))
                .toList();
    }
}
