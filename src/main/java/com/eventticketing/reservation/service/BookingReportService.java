package com.eventticketing.reservation.service;

import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.reservation.domain.BookingStatus;
import com.eventticketing.reservation.domain.PaymentStatus;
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
import java.util.Arrays;
import java.util.List;

/** Read-only operations view. One row per order, including orders without a payment. */
@Service
@RequiredArgsConstructor
public class BookingReportService {
    public record Row(long bookingId, long eventId, String eventName, String bookingStatus,
                      String paymentStatus, int quantity, BigDecimal totalAmount, BigDecimal paymentAmount,
                      Integer attempt, Instant createdAt, Instant expiresAt, Instant confirmedAt,
                      long issued, String issue) {}
    public record StatusTotal(String status, long bookings, long quantity) {}
    public record Report(Instant asOf, int page, int pageSize, long total, long quantity, long confirmedQuantity,
                         BigDecimal paidAmount, List<StatusTotal> byStatus, List<Row> rows) {}

    private static final int PAGE_SIZE = 25;
    // Holds expire lazily. Use the same instant in both queries without changing stored state.
    private static final String STATUS = """
            case when b.status = 'PENDING_PAYMENT' and b.expires_at <= :now
                 then 'EXPIRED' else b.status end
            """;
    private static final String FROM = """
            from booking b left join payment p on p.booking_id = b.id
            """;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(Long eventId, Long bookingId, String bookingStatus, String paymentStatus, int page) {
        if (page < 0 || (eventId != null && eventId < 1) || (bookingId != null && bookingId < 1)) {
            throw new BusinessRuleException("Use positive IDs and a non-negative page.");
        }
        Instant now = clock.instant();
        var args = new MapSqlParameterSource("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC));
        var filters = new ArrayList<String>();
        if (eventId != null) {
            filters.add("b.event_id = :event");
            args.addValue("event", eventId);
        }
        if (bookingId != null) {
            filters.add("b.id = :booking");
            args.addValue("booking", bookingId);
        }
        if (bookingStatus != null && !bookingStatus.isBlank()) {
            validate(bookingStatus, BookingStatus.values());
            filters.add(STATUS + " = :bookingStatus");
            args.addValue("bookingStatus", bookingStatus);
        }
        if ("NOT_STARTED".equals(paymentStatus)) {
            filters.add("p.id is null");
        } else if (paymentStatus != null && !paymentStatus.isBlank()) {
            validate(paymentStatus, PaymentStatus.values());
            filters.add("p.status = :paymentStatus");
            args.addValue("paymentStatus", paymentStatus);
        }
        String where = filters.isEmpty() ? "" : " where " + String.join(" and ", filters);
        String summary = "select " + STATUS + """
                 as effective_status, count(*) as orders, sum(b.quantity) as units,
                sum(case when p.status = 'SUCCEEDED' then p.amount else 0 end) as paid
                """ + FROM + where + " group by effective_status order by effective_status";
        record Group(StatusTotal counts, BigDecimal paid) {}
        var groups = jdbc.query(summary, args, (rs, i) -> new Group(
                new StatusTotal(rs.getString("effective_status"), rs.getLong("orders"), rs.getLong("units")),
                rs.getBigDecimal("paid")));
        var totals = groups.stream().map(Group::counts).toList();
        long total = totals.stream().mapToLong(StatusTotal::bookings).sum();
        long units = totals.stream().mapToLong(StatusTotal::quantity).sum();
        long confirmed = totals.stream().filter(t -> t.status().equals("CONFIRMED"))
                .mapToLong(StatusTotal::quantity).sum();
        BigDecimal paid = groups.stream().map(Group::paid).reduce(BigDecimal.ZERO, BigDecimal::add);
        int current = (int) Math.min(page, Math.max(0, total - 1) / PAGE_SIZE);
        args.addValue("offset", (long) current * PAGE_SIZE).addValue("size", PAGE_SIZE);
        // Count issued tickets only for the page. Joining seats or GA lines would multiply amounts.
        String details = "select " + STATUS + """
                 as effective_status, b.id, b.event_id, e.name, b.quantity, b.total_amount, b.created_at,
                b.expires_at, b.confirmed_at, coalesce(p.status,'NOT_STARTED') as payment_status,
                p.amount, p.attempt, (select count(*) from ticket t where t.booking_id = b.id) as issued,
                (select coalesce(sum(t.guest_count), 0) from ticket t where t.booking_id = b.id) as admissions
                """ + FROM + " join event e on e.id = b.event_id " + where
                + " order by b.created_at desc, b.id desc limit :size offset :offset";
        List<Row> rows = total == 0 ? List.of() : jdbc.query(details, args, (rs, i) -> row(rs));
        return new Report(now, current, PAGE_SIZE, total, units, confirmed, paid, totals, rows);
    }

    private static void validate(String value, Enum<?>[] values) {
        if (Arrays.stream(values).noneMatch(v -> v.name().equals(value))) {
            throw new BusinessRuleException("Unknown report status.");
        }
    }

    private static Instant instant(ResultSet rs, String field) throws SQLException {
        var datetime = rs.getObject(field, LocalDateTime.class);
        return datetime == null ? null : datetime.toInstant(ZoneOffset.UTC);
    }

    private static Row row(ResultSet rs) throws SQLException {
        String booking = rs.getString("effective_status"), payment = rs.getString("payment_status");
        int quantity = rs.getInt("quantity");
        long issued = rs.getLong("issued");
        var total = rs.getBigDecimal("total_amount");
        var charged = rs.getBigDecimal("amount");
        String issue = issue(booking, payment, quantity, rs.getLong("admissions"), total, charged);
        return new Row(rs.getLong("id"), rs.getLong("event_id"), rs.getString("name"), booking,
                payment, quantity, total, charged, rs.getObject("attempt", Integer.class),
                instant(rs,"created_at"), instant(rs,"expires_at"), instant(rs,"confirmed_at"), issued, issue);
    }

    static String issue(String booking, String payment, int quantity, long issued, BigDecimal total, BigDecimal amount) {
        if ("NEEDS_REVIEW".equals(payment)) return "Manual payment review required";
        if ("REFUND_PENDING".equals(payment)) return "Refund pending";
        if ("CONFIRMED".equals(booking) != "SUCCEEDED".equals(payment)) return "Booking and payment disagree";
        if ("SUCCEEDED".equals(payment) && total.compareTo(amount) != 0) return "Paid amount differs from total";
        if (issued != ("CONFIRMED".equals(booking) ? quantity : 0)) return "Check issued ticket count";
        if ("INITIATED".equals(payment) && !"PENDING_PAYMENT".equals(booking)) return "Unresolved charge after hold ended";
        return null;
    }
}
