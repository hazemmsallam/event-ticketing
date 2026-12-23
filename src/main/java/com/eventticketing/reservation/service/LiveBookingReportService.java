package com.eventticketing.reservation.service;

import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.reservation.dto.EventSeatMapResponse;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** A single inventory snapshot for staff, with no customer, ticket or payment identifiers. */
@Service
@RequiredArgsConstructor
public class LiveBookingReportService {
    public record Snapshot(@JsonFormat(shape = JsonFormat.Shape.STRING) Instant asOf,
                           EventSeatMapResponse map, List<Order> bookings) {}
    public record Order(long bookingId, String bookingStatus, String paymentStatus, int quantity,
                        BigDecimal totalAmount, @JsonFormat(shape = JsonFormat.Shape.STRING) Instant expiresAt,
                        List<Long> seatIds, List<Long> tableIds,
                        List<Admission> generalAdmission) {}
    public record Admission(Long sectionId, int quantity) {}

    // Separate rows avoid a cartesian product between seats, tables and GA lines.
    private static final String ORDERS = """
            select b.id, b.status, coalesce(p.status, 'NOT_STARTED') as payment_status,
                   b.quantity, b.total_amount, b.expires_at, item.seat_id, item.table_id, item.section_id, item.ga_qty
            from booking b
            left join payment p on p.booking_id = b.id
            left join (
                select booking_id, seat_id, null as table_id, null as section_id, null as ga_qty
                from booking_seat where event_id = :event and status in ('HELD', 'BOOKED')
                union all
                select booking_id, null, table_id, null, null
                from booking_table where event_id = :event and status in ('HELD', 'BOOKED')
                union all
                select booking_id, null, null, section_id, quantity
                from booking_ga_line where event_id = :event
            ) item on item.booking_id = b.id
            where b.event_id = :event
              and (b.status = 'CONFIRMED' or (b.status = 'PENDING_PAYMENT' and b.expires_at > :now))
            order by b.id desc, item.seat_id, item.table_id, item.section_id
            """;

    private final ReservationService reservations;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot live(Long eventId) {
        if (eventId == null || eventId < 1) throw new BusinessRuleException("Use a positive event ID.");
        Instant now = clock.instant();
        var map = reservations.getOccupancyAt(eventId, now);
        var args = new MapSqlParameterSource("event", eventId)
                .addValue("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC));
        return new Snapshot(now, map, jdbc.query(ORDERS, args, LiveBookingReportService::readOrders));
    }

    private static List<Order> readOrders(ResultSet rs) throws SQLException {
        List<Order> orders = new ArrayList<>();
        Order current = null;
        while (rs.next()) {
            long id = rs.getLong("id");
            if (current == null || current.bookingId() != id) {
                current = new Order(id, rs.getString("status"), rs.getString("payment_status"),
                        rs.getInt("quantity"), rs.getBigDecimal("total_amount"),
                        rs.getObject("expires_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
                orders.add(current);
            }
            Long seatId = rs.getObject("seat_id", Long.class);
            if (seatId != null) current.seatIds().add(seatId);
            Long tableId = rs.getObject("table_id", Long.class);
            if (tableId != null) current.tableIds().add(tableId);
            // Legacy GA orders can carry a quantity without a resolved section.
            Integer quantity = rs.getObject("ga_qty", Integer.class);
            if (quantity != null) {
                current.generalAdmission().add(new Admission(rs.getObject("section_id", Long.class), quantity));
            }
        }
        return orders;
    }
}
