package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.SeatRepository;
import com.eventticketing.common.security.CustomerId;
import com.eventticketing.payment.PaymentResult;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.dto.BookingResponse;
import com.eventticketing.reservation.dto.CreateBookingRequest;
import com.eventticketing.reservation.dto.EventAvailabilityResponse;
import com.eventticketing.reservation.dto.EventSeatMapResponse;
import com.eventticketing.reservation.dto.GeneralAdmissionSelection;
import com.eventticketing.reservation.dto.PaymentResponse;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import com.eventticketing.reservation.repository.PaymentRepository;
import com.eventticketing.reservation.repository.SeatTicketStockRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Spring transaction boundaries for the existing booking API. Each collaborator runs
 * synchronously in the caller's transaction. In particular, a provider call must not span
 * initiation, receipt recording and finalization.
 */
@Service
public class ReservationService implements PaymentOperations {
    private final AvailabilityQueries availability;
    private final Clock clock;
    private final HoldCommands holds;
    private final PaymentTransactions payments;
    private final PaymentRecovery recovery;

    public ReservationService(BookingRepository bookingRepository,
                              BookingSeatRepository bookingSeatRepository,
                              PaymentRepository paymentRepository,
                              EventRepository eventRepository,
                              SeatRepository seatRepository,
                              SeatTicketStockRepository ticketStock,
                              ReservationProperties properties,
                              Clock clock) {
        availability = new AvailabilityQueries(eventRepository, seatRepository, bookingRepository,
                bookingSeatRepository, ticketStock, properties, clock);
        this.clock = clock;

        var locks = new BookingLocks(bookingRepository, eventRepository, paymentRepository);
        var stock = new TicketStock(ticketStock);
        var inventory = new HoldInventory(bookingRepository, bookingSeatRepository, seatRepository,
                stock, properties);
        holds = new HoldCommands(bookingRepository, eventRepository, paymentRepository, properties, clock,
                locks, inventory);
        payments = new PaymentTransactions(bookingRepository, paymentRepository, locks, stock,
                new TicketIssuer(stock), clock);
        recovery = new PaymentRecovery(paymentRepository, bookingRepository, properties, locks, payments, clock);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookingResponse createBooking(CreateBookingRequest request, CustomerId customer) {
        return holds.createBooking(request, customer);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookingResponse changeItems(Long bookingId, String customerRef, List<Long> seatIds,
                                       List<GeneralAdmissionSelection> generalAdmission) {
        return holds.changeItems(bookingId, customerRef, seatIds, generalAdmission);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookingResponse changeItems(Long bookingId, String customerRef, List<Long> seatIds,
                                       List<GeneralAdmissionSelection> generalAdmission, List<Long> tableIds) {
        return holds.changeItems(bookingId, customerRef, seatIds, generalAdmission, tableIds);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookingResponse changeSeats(Long bookingId, String customerRef, List<Long> seatIds) {
        return holds.changeSeats(bookingId, customerRef, seatIds);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookingResponse cancelBooking(Long bookingId, String customerRef) {
        return holds.cancelBooking(bookingId, customerRef);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseCancelledEventHolds(Event event) {
        holds.releaseCancelledEventHolds(event);
    }

    // Customer reads lazily expire holds and therefore require a write transaction.

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookingResponse getBooking(Long bookingId, String customerRef) {
        return holds.getBooking(bookingId, customerRef);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<BookingResponse> listBookings(String customerRef) {
        return holds.listBookings(customerRef);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentContext beginPayment(Long bookingId, String customerRef) {
        return payments.beginPayment(bookingId, customerRef);
    }

    @Override
    @Transactional
    public void recordChargeIssued(Long paymentId, String reference) {
        payments.recordChargeIssued(paymentId, reference);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentResponse applyPaymentResult(Long paymentId, PaymentResult result) {
        return payments.applyPaymentResult(paymentId, result);
    }

    @Transactional(readOnly = true)
    public List<PaymentSummary> findPaymentsToReconcile() {
        return recovery.findPaymentsToReconcile();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordReconcileFailure(Long paymentId, String error) {
        recovery.recordReconcileFailure(paymentId, error);
    }

    @Transactional(readOnly = true)
    public long countPaymentsNeedingReview() {
        return recovery.countPaymentsNeedingReview();
    }

    @Transactional(readOnly = true)
    public List<PaymentReviewItem> listPaymentsNeedingReview() {
        return recovery.listPaymentsNeedingReview();
    }

    @Transactional
    public void requeueForReconciliation(Long paymentId) {
        recovery.requeueForReconciliation(paymentId);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReconcileOutcome reconcile(Long paymentId, Optional<PaymentResult> gatewayResult) {
        return recovery.reconcile(paymentId, gatewayResult);
    }

    @Override
    @Transactional
    public void markRefunded(Long paymentId, String reference) {
        recovery.markRefunded(paymentId, reference);
    }

    @Transactional(readOnly = true)
    public EventSeatMapResponse getSeatMap(Long eventId) {
        return getSeatMapAt(eventId, clock.instant());
    }

    @Transactional(readOnly = true)
    public EventSeatMapResponse getSeatMapAt(Long eventId, Instant now) {
        return availability.map(eventId, now, AvailabilityQueries.View.FULL);
    }

    /** The staff snapshot counts physical occupancy even when ticket sales are closed. */
    @Transactional(readOnly = true)
    public EventSeatMapResponse getOccupancyAt(Long eventId, Instant now) {
        return availability.map(eventId, now, AvailabilityQueries.View.OCCUPANCY);
    }

    @Transactional(readOnly = true)
    public EventSeatMapResponse getPriceSummary(Long eventId) {
        return getPriceSummaryAt(eventId, clock.instant());
    }

    @Transactional(readOnly = true)
    public EventSeatMapResponse getPriceSummaryAt(Long eventId, Instant now) {
        return availability.map(eventId, now, AvailabilityQueries.View.PRICES);
    }

    @Transactional(readOnly = true)
    public EventAvailabilityResponse getAvailability(Long eventId) {
        return availability.getAvailability(eventId);
    }
}
