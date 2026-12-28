package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.reservation.domain.Booking;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;

/** Shared lock order for changes to an existing booking. Called inside the facade transaction. */
@RequiredArgsConstructor
final class BookingLocks {
    private final BookingRepository bookingRepository;
    private final EventRepository eventRepository;
    private final PaymentRepository paymentRepository;

    void lockEventForPayment(Long paymentId) {
        paymentRepository.findEventId(paymentId).ifPresent(eventId ->
                eventRepository.findByIdForUpdate(eventId));
    }

    /** Consistent lock order shared by edits, payment initiation and cancellation. */
    Booking getOwnedBookingForUpdate(Long bookingId, String customerRef) {
        Long eventId = bookingRepository.findEventId(bookingId)
                .orElseThrow(() -> ResourceNotFoundException.of("Booking", bookingId));
        eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> ResourceNotFoundException.of("Event", eventId));
        return bookingRepository.findByIdForUpdate(bookingId)
                .filter(booking -> booking.getCustomerRef().equals(customerRef))
                .orElseThrow(() -> ResourceNotFoundException.of("Booking", bookingId));
    }
}
