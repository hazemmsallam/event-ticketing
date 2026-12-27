package com.eventticketing.reservation.service;

import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.reservation.dto.EventSeatMapResponse;
import com.eventticketing.reservation.service.LiveBookingReportService.Order;
import com.eventticketing.web.admin.LiveBookingReportController;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.contains;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LiveBookingReportTest {
    private static final String PATH = "/api/admin/booking-report/live/4";

    @Test
    void rejectsMissingInvalidOrDisabledKeyBeforeReadingInventory() throws Exception {
        var service = mock(LiveBookingReportService.class);
        var controller = new LiveBookingReportController(service, "test-only");
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(get(PATH)).andExpect(status().isForbidden());
        mvc.perform(get(PATH).header("X-Admin-Key", "wrong")).andExpect(status().isForbidden());
        assertThat(new LiveBookingReportController(service, "").live("", 4L).getStatusCode().value())
                .isEqualTo(403);
        verifyNoInteractions(service);
    }

    @Test
    void combinesSeatAndAdmissionRowsAtTheMapCutoffWithoutPersonalData() throws Exception {
        var reservations = mock(ReservationService.class);
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        Instant now = Instant.parse("2026-03-01T12:00:00Z");
        var service = new LiveBookingReportService(reservations, jdbc, Clock.fixed(now, ZoneOffset.UTC));
        assertThatThrownBy(() -> service.live(0L)).isInstanceOf(BusinessRuleException.class);
        verifyNoInteractions(reservations, jdbc);

        when(reservations.getOccupancyAt(4L, now)).thenReturn(new EventSeatMapResponse(
                4L, 8L, "Hall", true, 800, 500, 2, 0, 2, 0, List.of(), List.of(), List.of(),
                List.of(), 10, false, "GOLD-GOLD", 0));
        var rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, true, true, false);
        when(rs.getLong("id")).thenReturn(51L);
        when(rs.getString("status")).thenReturn("PENDING_PAYMENT");
        when(rs.getString("payment_status")).thenReturn("NOT_STARTED");
        when(rs.getInt("quantity")).thenReturn(5);
        when(rs.getBigDecimal("total_amount")).thenReturn(new BigDecimal("72.50"));
        when(rs.getObject("expires_at", LocalDateTime.class)).thenReturn(LocalDateTime.parse("2026-03-01T12:10:00"));
        when(rs.getObject("seat_id", Long.class)).thenReturn(null, 10L, 14L);
        when(rs.getObject("ga_qty", Integer.class)).thenReturn(3, null, null);
        when(rs.getObject("section_id", Long.class)).thenReturn(7L);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class),
                ArgumentMatchers.<ResultSetExtractor<List<Order>>>any())).thenAnswer(invocation -> {
            MapSqlParameterSource args = invocation.getArgument(1);
            assertThat(args.getValue("event")).isEqualTo(4L);
            assertThat(args.getValue("now")).isEqualTo(LocalDateTime.ofInstant(now, ZoneOffset.UTC));
            ResultSetExtractor<List<Order>> extractor = invocation.getArgument(2);
            return extractor.extractData(rs);
        });
        var mvc = MockMvcBuilders.standaloneSetup(new LiveBookingReportController(service, "test-only")).build();
        mvc.perform(get(PATH).header("X-Admin-Key", "test-only"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$", aMapWithSize(3)))
                .andExpect(jsonPath("$.asOf").value(now.toString()))
                .andExpect(jsonPath("$.map.eventId").value(4))
                .andExpect(jsonPath("$.bookings.length()").value(1))
                .andExpect(jsonPath("$.bookings[0]", aMapWithSize(9)))
                .andExpect(jsonPath("$.bookings[0].tableIds").isEmpty())
                .andExpect(jsonPath("$.bookings[0].bookingId").value(51))
                .andExpect(jsonPath("$.bookings[0].bookingStatus").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.bookings[0].paymentStatus").value("NOT_STARTED"))
                .andExpect(jsonPath("$.bookings[0].quantity").value(5))
                .andExpect(jsonPath("$.bookings[0].totalAmount").value(72.5))
                .andExpect(jsonPath("$.bookings[0].expiresAt").value("2026-03-01T12:10:00Z"))
                .andExpect(jsonPath("$.bookings[0].seatIds", contains(10, 14)))
                .andExpect(jsonPath("$.bookings[0].generalAdmission[0]", aMapWithSize(2)))
                .andExpect(jsonPath("$.bookings[0].generalAdmission[0].sectionId").value(7))
                .andExpect(jsonPath("$.bookings[0].generalAdmission[0].quantity").value(3));
        verify(reservations).getOccupancyAt(4L, now);
    }
}
