package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.dto.TableOffer;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.common.security.CustomerId;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.domain.Booking;
import com.eventticketing.reservation.domain.BookingGaLine;
import com.eventticketing.reservation.domain.BookingSeat;
import com.eventticketing.reservation.domain.BookingSeatStatus;
import com.eventticketing.reservation.domain.BookingStatus;
import com.eventticketing.reservation.domain.BookingTable;
import com.eventticketing.reservation.domain.PaymentStatus;
import com.eventticketing.reservation.dto.BookingResponse;
import com.eventticketing.reservation.dto.CreateBookingRequest;
import com.eventticketing.reservation.dto.GeneralAdmissionSelection;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Hold lifecycle, including lazy expiry on reads. The facade owns every transaction. */
@RequiredArgsConstructor
final class HoldCommands {
    private final BookingRepository bookingRepository;
    private final EventRepository eventRepository;
    private final PaymentRepository paymentRepository;
    private final ReservationProperties properties;
    private final Clock clock;
    private final BookingLocks locks;
    private final HoldInventory inventory;

    /**
     * Holds individual seats, whole tables and general admission in one order. Every item is reserved in this
     * transaction, or none is.
     *
     * <p>The event row lock serialises every capacity decision for the event. Seats are also
     * guarded by the database unique index, but GA tickets have no identity, so their section
     * counts are only correct because they run under this lock with READ_COMMITTED (a REPEATABLE
     * READ snapshot taken before the lock could miss a competing booking that just committed).
     */
    BookingResponse createBooking(CreateBookingRequest request, CustomerId customer) {
        Event event = eventRepository.findByIdForUpdate(request.eventId())
                .orElseThrow(() -> ResourceNotFoundException.of("Event", request.eventId()));
        // The event lock protects its inventory, but a second request by this
        // customer may be creating a hold on a different event concurrently.
        bookingRepository.lockCustomerForHold(customer.ref());
        Instant now = clock.instant();
        requireOpenForBooking(event, now);
        requireNoActiveHold(customer, now);
        var quantities = inventory.automaticQuantities(request);
        var selection = inventory.normalizeSelection(event, request.seatIds(), request.generalAdmission(),
                request.tableIds(), quantities.values().stream().mapToLong(Integer::longValue).sum());

        // Free expired holds so their seats and GA tickets become available. Flush the releases
        // now: Hibernate orders INSERTs before UPDATEs within one flush, so the release
        // (UPDATE -> active_lock NULL) must reach the DB before the new hold's INSERT.
        releaseExpiredForEvent(event.getId(), now);

        if (!quantities.isEmpty()) {
            inventory.assignSeats(event, selection, quantities, now);
        }
        List<Seat> seats = inventory.resolveSeats(event, selection.seatIds());
        inventory.requireAvailable(event, selection, selection.seatIds(), null, now);
        Map<Long, Section> gaSections = inventory.resolveGaSections(event, selection.gaQuantities().keySet());
        selection.gaQuantities().forEach((sectionId, quantity) ->
                inventory.requireGaCapacity(event, gaSections.get(sectionId), quantity, 0, now));

        Booking booking = newBooking(event, customer, now);
        for (var table : selection.tables()) booking.getTables().add(new BookingTable(booking, table));
        for (Seat seat : seats) {
            booking.addBookingSeat(BookingPricing.newSeatLine(event, seat, selection.plan().owner(seat.getId())));
        }
        selection.gaQuantities().forEach((sectionId, quantity) ->
                booking.addGaLine(BookingPricing.newGaLine(event, gaSections.get(sectionId), quantity)));
        return saveHold(booking);
    }

    private void requireOpenForBooking(Event event, Instant now) {
        if (event.hasEnded(now)) {
            throw new BusinessRuleException("This event has ended. Booking is closed.");
        }
        if (event.getStatus() != EventStatus.PUBLISHED) {
            throw new BusinessRuleException(
                    "Event is not open for booking (status " + event.getStatus() + ").");
        }
    }

    /**
     * One live hold per customer. Without this, a single account can hold inventory across every
     * event at once — the payload cap only limits one request, not how many requests you make.
     *
     * <p>Deliberately scoped to the whole account rather than per event: an attacker spreading
     * holds across events does the same damage as concentrating them.
     */
    private void requireNoActiveHold(CustomerId customer, Instant now) {
        List<Booking> active = bookingRepository.findActiveHolds(customer.ref(), now);
        if (!active.isEmpty()) {
            throw new ConflictException("You already have seats on hold (booking " + active.get(0).getId()
                    + "). Pay for it or cancel it before starting another.");
        }
    }

    private Booking newBooking(Event event, CustomerId customer, Instant now) {
        Booking booking = new Booking();
        booking.setEvent(event);
        booking.setCustomerRef(customer.ref());
        booking.setStatus(BookingStatus.PENDING_PAYMENT);
        Instant deadline = now.plus(properties.holdDuration());
        booking.setExpiresAt(event.hasEnded(deadline) ? event.getEndAt() : deadline);
        return booking;
    }

    /** Called only under the event write lock during permanent cancellation.
     * A successful in-flight charge will enter the existing refund workflow. */
    void releaseCancelledEventHolds(Event event) {
        if (event.getStatus() != EventStatus.CANCELLED) {
            throw new IllegalArgumentException("The event has not been cancelled.");
        }
        Instant now = clock.instant();
        for (Booking booking : bookingRepository.findByEventIdAndStatus(event.getId(), BookingStatus.PENDING_PAYMENT)) {
            booking.setStatus(booking.isExpired(now) ? BookingStatus.EXPIRED : BookingStatus.CANCELLED);
            releaseHeldSeats(booking);
        }
    }

    BookingResponse cancelBooking(Long bookingId, String customerRef) {
        Booking booking = locks.getOwnedBookingForUpdate(bookingId, customerRef);
        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT) {
            throw new BusinessRuleException(
                    "Only a pending booking can be cancelled (status " + booking.getStatus() + ").");
        }
        if (booking.isExpired(clock.instant())) {
            expire(booking);
            return BookingResponse.from(booking);
        }
        requireNoUnresolvedPayment(booking);
        booking.setStatus(BookingStatus.CANCELLED);
        releaseHeldSeats(booking);
        return BookingResponse.from(booking);
    }

    private void requireNoUnresolvedPayment(Booking booking) {
        paymentRepository.findByBookingId(booking.getId()).ifPresent(payment -> {
            if (payment.getStatus() != PaymentStatus.FAILED) {
                throw new ConflictException("The booking cannot change while a payment is processing or unresolved.");
            }
        });
    }

    /**
     * Replaces the whole selection of a pending booking: seats and GA tickets can be added,
     * removed, or have their quantity changed, and the result must satisfy the same rules as a new
     * booking. Unchanged seats and GA lines keep the price they were held at; only newly added
     * items are priced now. The original hold deadline is preserved, so repeated edits cannot
     * keep inventory held forever.
     */
    BookingResponse changeItems(Long bookingId, String customerRef, List<Long> seatIds,
                                List<GeneralAdmissionSelection> generalAdmission) {
        return changeItems(bookingId, customerRef, seatIds, generalAdmission, null);
    }

    BookingResponse changeItems(Long bookingId, String customerRef, List<Long> seatIds,
                                List<GeneralAdmissionSelection> generalAdmission, List<Long> tableIds) {
        Booking booking = locks.getOwnedBookingForUpdate(bookingId, customerRef);
        return replaceItems(booking, seatIds, generalAdmission, tableIds);
    }

    /** Replaces only the seats of a pending booking, keeping its GA tickets as they are. */
    BookingResponse changeSeats(Long bookingId, String customerRef, List<Long> seatIds) {
        Booking booking = locks.getOwnedBookingForUpdate(bookingId, customerRef);
        List<GeneralAdmissionSelection> keep = booking.getGaLines().stream()
                .filter(line -> line.getSection() != null)
                .map(line -> new GeneralAdmissionSelection(line.getSection().getId(), line.getQuantity()))
                .toList();
        return replaceItems(booking, seatIds, keep, null);
    }

    private BookingResponse replaceItems(Booking booking, List<Long> seatIds,
                                         List<GeneralAdmissionSelection> generalAdmission, List<Long> tableIds) {
        Instant now = clock.instant();
        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT) {
            throw new BusinessRuleException(
                    "Only a pending booking can be changed (status " + booking.getStatus() + ").");
        }
        Event event = booking.getEvent();
        requireOpenForBooking(event, now);
        if (booking.isExpired(now)) {
            throw new BusinessRuleException("The hold has expired. Please start a new booking.");
        }
        // The charged amount is fixed when payment begins; the order must not change under it.
        requireNoUnresolvedPayment(booking);
        if (tableIds == null && !booking.heldTables().isEmpty()) {
            throw new ConflictException("This booking contains tables. Update the app to edit it.");
        }
        var selection = inventory.normalizeSelection(event, seatIds, generalAdmission, tableIds, 0);

        releaseExpiredForEvent(event.getId(), now);

        // Validate everything before touching the booking.
        Map<Long, BookingSeat> heldBySeat = new LinkedHashMap<>();
        booking.heldSeats().forEach(bs -> heldBySeat.put(bs.getSeat().getId(), bs));
        Set<Long> seatsToAdd = new LinkedHashSet<>(selection.seatIds());
        seatsToAdd.removeAll(heldBySeat.keySet());
        List<Seat> addedSeats = inventory.resolveSeats(event, seatsToAdd);
        inventory.requireAvailable(event, selection, seatsToAdd, booking.getId(), now);

        Map<Long, BookingGaLine> linesBySection = new LinkedHashMap<>();
        booking.getGaLines().stream()
                .filter(line -> line.getSection() != null)
                .forEach(line -> linesBySection.put(line.getSection().getId(), line));
        Map<Long, Section> gaSections = inventory.resolveGaSections(event, selection.gaQuantities().keySet());
        selection.gaQuantities().forEach((sectionId, quantity) -> {
            BookingGaLine current = linesBySection.get(sectionId);
            int held = current == null ? 0 : current.getQuantity();
            if (quantity > held) {
                inventory.requireGaCapacity(event, gaSections.get(sectionId), quantity, held, now);
            }
        });

        // Apply: release dropped seats, hold new ones, and reshape the GA lines.
        heldBySeat.forEach((seatId, line) -> {
            if (!selection.seatIds().contains(seatId)) {
                line.setStatus(BookingSeatStatus.RELEASED);
            }
        });
        var remaining = selection.tables().stream().collect(Collectors.toMap(TableOffer::tableId,
                Function.identity(), (a, b) -> a, LinkedHashMap::new));
        for (var line : booking.heldTables()) {
            if (remaining.remove(line.getTableId()) == null) line.setStatus(BookingSeatStatus.RELEASED);
        }
        remaining.values().forEach(t -> booking.getTables().add(new BookingTable(booking, t)));
        for (Seat seat : addedSeats) {
            booking.addBookingSeat(BookingPricing.newSeatLine(event, seat, selection.plan().owner(seat.getId())));
        }
        booking.getGaLines().removeIf(line -> line.getSection() == null
                || !selection.gaQuantities().containsKey(line.getSection().getId()));
        selection.gaQuantities().forEach((sectionId, quantity) -> {
            BookingGaLine current = linesBySection.get(sectionId);
            if (current != null) {
                current.setQuantity(quantity);
            } else {
                booking.addGaLine(BookingPricing.newGaLine(event, gaSections.get(sectionId), quantity));
            }
        });
        return saveHold(booking);
    }

    private BookingResponse saveHold(Booking booking) {
        BookingPricing.recalculateTotals(booking);
        try {
            bookingRepository.saveAndFlush(booking);
        } catch (DataIntegrityViolationException ex) {
            // Lost the race on the active-seat unique index.
            throw new ConflictException(
                    "One or more selected seats were just taken. Please choose different seats.");
        }
        return BookingResponse.from(booking);
    }

    // ------------------------------------------------------------------ expiry

    // There is no background sweeper. A lapsed hold is marked EXPIRED lazily: by the next booking
    // or edit on its event (releaseExpiredForEvent), or when its owner reads it (expireIfLapsed).
    // Availability never depends on that bookkeeping, because every capacity and seat-status
    // check compares expires_at with now.

    private void releaseExpiredForEvent(Long eventId, Instant now) {
        List<Booking> expired = bookingRepository.findByEventIdAndStatusAndExpiresAtLessThanEqual(
                eventId, BookingStatus.PENDING_PAYMENT, now);
        expired.forEach(this::expire);
        bookingRepository.flush();
    }

    private void expire(Booking booking) {
        booking.setStatus(BookingStatus.EXPIRED);
        releaseHeldSeats(booking);
    }

    private void releaseHeldSeats(Booking booking) {
        booking.heldTables().forEach(t -> t.setStatus(BookingSeatStatus.RELEASED));
        for (BookingSeat seat : booking.getBookingSeats()) {
            if (seat.getStatus() == BookingSeatStatus.HELD) {
                seat.setStatus(BookingSeatStatus.RELEASED);
            }
        }
    }

    // ------------------------------------------------------------------ reads

    BookingResponse getBooking(Long bookingId, String customerRef) {
        Booking booking = getOwnedBooking(bookingId, customerRef);
        return BookingResponse.from(expireIfLapsed(booking, clock.instant()));
    }

    List<BookingResponse> listBookings(String customerRef) {
        Instant now = clock.instant();
        return bookingRepository.findByCustomerRefOrderByCreatedAtDescIdDesc(customerRef).stream()
                .map(booking -> BookingResponse.from(expireIfLapsed(booking, now)))
                .toList();
    }

    /**
     * Marks a lapsed pending hold EXPIRED so its owner sees the real state. The write takes the
     * same event-then-booking locks as payment and edits, and re-checks under them, so it cannot
     * race a payment that is confirming the hold.
     */
    private Booking expireIfLapsed(Booking booking, Instant now) {
        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT || !booking.isExpired(now)) {
            return booking;
        }
        Booking locked = locks.getOwnedBookingForUpdate(booking.getId(), booking.getCustomerRef());
        if (locked.getStatus() == BookingStatus.PENDING_PAYMENT && locked.isExpired(now)) {
            expire(locked);
        }
        return locked;
    }

    /**
     * Loads a booking only if it belongs to {@code customerRef}. A booking owned by someone else
     * is reported as not found so ids cannot be probed for existence.
     */
    private Booking getOwnedBooking(Long bookingId, String customerRef) {
        return bookingRepository.findById(bookingId)
                .filter(booking -> booking.getCustomerRef().equals(customerRef))
                .orElseThrow(() -> ResourceNotFoundException.of("Booking", bookingId));
    }
}
