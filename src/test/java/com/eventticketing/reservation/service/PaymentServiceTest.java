package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.SeatRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.payment.PaymentGateway;
import com.eventticketing.payment.PaymentResult;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.domain.*;
import com.eventticketing.reservation.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Simulate a change during a successful gateway call, keeping the real reservation state transitions. */
class PaymentServiceTest {
    private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");
    private final PaymentGateway gateway = proxy(PaymentGateway.class);
    private final Booking booking = new Booking();
    private final Event event = new Event();
    private Payment payment;
    private ReservationService reservations;
    private PaymentService service;

    private static <T> T proxy(Class<T> type) {
        return mock(type, withSettings().mockMaker(org.mockito.MockMakers.PROXY));
    }

    @BeforeEach
    void pendingHold() {
        var bookings = proxy(BookingRepository.class);
        var payments = proxy(PaymentRepository.class);
        var events = proxy(EventRepository.class);
        var hall = new HallLayout();
        hall.setCapacity(5);
        event.setLayout(hall);
        event.setId(1L);
        event.setStatus(EventStatus.PUBLISHED);
        event.setEndAt(NOW.plusSeconds(3600));
        booking.setEvent(event);
        booking.setId(2L);
        booking.setCustomerRef("buyer");
        booking.setStatus(BookingStatus.PENDING_PAYMENT);
        booking.setExpiresAt(NOW.plusSeconds(300));
        booking.setTotalAmount(BigDecimal.TEN);
        var admission = new BookingGaLine();
        admission.setQuantity(1);
        booking.addGaLine(admission);
        when(events.findByIdForUpdate(1L)).thenReturn(Optional.of(event));
        when(bookings.findEventId(2L)).thenReturn(Optional.of(1L));
        when(bookings.findByIdForUpdate(2L)).thenReturn(Optional.of(booking));
        when(bookings.findByEventIdAndStatus(1L, BookingStatus.PENDING_PAYMENT)).thenReturn(List.of(booking));
        when(payments.saveAndFlush(any(Payment.class))).thenAnswer(call -> {
            payment = call.getArgument(0);
            payment.setId(3L);
            return payment;
        });
        when(payments.findByBookingId(2L)).thenAnswer(call -> Optional.ofNullable(payment));
        when(payments.findById(3L)).thenAnswer(call -> Optional.of(payment));
        when(payments.findEventId(3L)).thenReturn(Optional.of(1L));
        reservations = new ReservationService(bookings, proxy(BookingSeatRepository.class), payments, events,
                proxy(SeatRepository.class), proxy(SeatTicketStockRepository.class),
                new ReservationProperties(Duration.ofMinutes(5), 10, Duration.ofMinutes(1)),
                Clock.fixed(NOW, ZoneOffset.UTC));
        service = new PaymentService(reservations, gateway);
    }

    enum Change { EVENT_CANCELLED, HOLD_EXPIRED, EVENT_ENDED }

    private void approveDuring(Change change) {
        when(gateway.charge("buyer", BigDecimal.TEN, "booking-2-1")).thenAnswer(call -> {
            switch (change) {
                case EVENT_CANCELLED -> {
                    event.setStatus(EventStatus.CANCELLED);
                    reservations.releaseCancelledEventHolds(event);
                }
                case HOLD_EXPIRED -> booking.setExpiresAt(NOW);
                case EVENT_ENDED -> event.setEndAt(NOW);
            }
            return PaymentResult.ok("charge-3");
        });
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void refundsAnApprovedChargeOnceWhenTheBookingBecomesUnavailable(Change change) {
        approveDuring(change);
        doAnswer(call -> {
            assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUND_PENDING);
            assertThat(payment.getReference()).isEqualTo("charge-3");
            return null;
        }).when(gateway).refund("charge-3");

        assertThatThrownBy(() -> service.pay(2L, "buyer"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("was refunded");
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(booking.getTickets()).isEmpty();
        verify(gateway).refund("charge-3");
        assertThat(reservations.reconcile(3L, Optional.of(PaymentResult.ok("charge-3"))).refundNeeded()).isFalse();
    }

    @Test
    void unconfirmedRefundKeepsItsClaimAndDoesNotReportSuccess() {
        approveDuring(Change.HOLD_EXPIRED);
        doThrow(new IllegalStateException("timeout")).when(gateway).refund("charge-3");
        assertThatThrownBy(() -> service.pay(2L, "buyer"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("refund is unconfirmed");
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUND_PENDING);
        assertThat(payment.getReference()).isEqualTo("charge-3");
        assertThat(payment.getReconcileAttempts()).isOne();
        assertThat(booking.getTickets()).isEmpty();
        verify(gateway).refund("charge-3");
    }

    @Test
    void ordinaryApprovalIssuesATicketWithoutARefund() {
        when(gateway.charge("buyer", BigDecimal.TEN, "booking-2-1")).thenReturn(PaymentResult.ok("charge-3"));
        assertThat(service.pay(2L, "buyer").success()).isTrue();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(booking.getTickets()).hasSize(1);
        verify(gateway, never()).refund(any());
    }

    @Test
    void declineNeverTriggersARefund() {
        when(gateway.charge("buyer", BigDecimal.TEN, "booking-2-1")).thenReturn(PaymentResult.failed("declined"));
        assertThat(service.pay(2L, "buyer").success()).isFalse();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(booking.getTickets()).isEmpty();
        verify(gateway, never()).refund(any());
    }

    @Test
    void timeoutPreservesTheAttemptUntilItsOutcomeIsKnown() {
        when(gateway.charge(eq("buyer"), eq(BigDecimal.TEN), anyString()))
                .thenThrow(new IllegalStateException("timeout"));

        assertThatThrownBy(() -> service.pay(2L, "buyer"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("still processing");
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.INITIATED);
        assertThat(payment.getIdempotencyKey()).isEqualTo("booking-2-1");
        assertThatThrownBy(() -> service.pay(2L, "buyer"))
                .isInstanceOf(ConflictException.class);
        verify(gateway, times(1)).charge(any(), any(), any());

        reservations.reconcile(3L, Optional.of(PaymentResult.ok("recovered")));
        reservations.reconcile(3L, Optional.of(PaymentResult.ok("recovered")));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(booking.getTickets()).hasSize(1);
        assertThat(booking.getPaymentRef()).isEqualTo("recovered");
    }

    @Test
    void retryAfterDeclineUsesANewKeyAndTheCurrentTotal() {
        when(gateway.charge("buyer", BigDecimal.TEN, "booking-2-1")).thenReturn(PaymentResult.failed("declined"));
        assertThat(service.pay(2L, "buyer").success()).isFalse();
        booking.setTotalAmount(BigDecimal.ONE);
        when(gateway.charge("buyer", BigDecimal.ONE, "booking-2-2")).thenReturn(PaymentResult.ok("retry"));
        assertThat(service.pay(2L, "buyer").success()).isTrue();
        assertThat(payment.getAmount()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(payment.getAttempt()).isEqualTo(2);
        assertThat(booking.getTickets()).hasSize(1);
    }

    @Test
    void manualReviewAndRequeueKeepTheOriginalPaymentAttempt() {
        var ctx = reservations.beginPayment(2L, "buyer");
        for (int i = 0; i < 6; i++) {
            reservations.recordReconcileFailure(ctx.paymentId(), "lookup failed");
        }
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.NEEDS_REVIEW);
        assertThat(payment.getReconcileAttempts()).isEqualTo(6);
        reservations.requeueForReconciliation(ctx.paymentId());
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.INITIATED);
        assertThat(payment.getReconcileAttempts()).isZero();
        assertThat(payment.getLastReconcileAt()).isNull();
        assertThat(payment.getLastReconcileError()).isNull();
        assertThat(payment.getIdempotencyKey()).isEqualTo(ctx.idempotencyKey());
        verifyNoInteractions(gateway);
    }
}
