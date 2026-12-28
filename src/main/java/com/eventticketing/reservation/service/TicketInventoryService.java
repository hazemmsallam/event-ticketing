package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.service.TablePlan;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.catalog.repository.SeatRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.reservation.domain.SeatTicketStock;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.SeatTicketStockRepository;
import com.eventticketing.reservation.repository.TicketRepository;
import com.eventticketing.reservation.service.TicketWorkbook.Row;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class TicketInventoryService {
    private final EventRepository events;
    private final HallLayoutRepository halls;
    private final SeatRepository seats;
    private final BookingRepository bookings;
    private final SeatTicketStockRepository stock;
    private final TicketRepository issued;
    private final Clock clock;

    public record Inventory(boolean external, int total, int assigned, long issued,
                            String blockReason, List<String> missingLabels) {}
    public record Match(int rowNumber, String seatLabel, String ticketNumber,
                        String sectionName, Long sectionId, String error) {}
    public record Preview(Inventory inventory, List<Match> rows, int matched,
                          List<String> missingLabels, String previewToken) {}

    /** One workbook row is one supplier code, even for an eight-person table. */
    private record Target(Long seatId, Long tableId, Long sectionId, String sectionName, String identity,
                          boolean assigned) {
        SeatTicketStock assign(Long eventId, String number, String code) {
            return tableId == null ? new SeatTicketStock(eventId, seatId, number, code)
                    : SeatTicketStock.forTable(eventId, tableId, number, code);
        }
    }
    private record Snapshot(Inventory inventory, Map<String, Target> targets) {}
    private record Plan(Preview preview, List<SeatTicketStock> assignments) {}

    /** Check the entire event, including table passes and assignments outside the current map. */
    @Transactional(readOnly = true)
    public boolean hasLinkedTickets(long eventId) {
        return stock.existsByEventId(eventId) || issued.existsByEventId(eventId);
    }

    @Transactional(readOnly = true)
    public Inventory inventory(long eventId) {
        return snapshot(event(eventId)).inventory();
    }

    @Transactional(readOnly = true)
    public byte[] template(long eventId) {
        return TicketWorkbook.template(inventory(eventId).missingLabels());
    }

    @Transactional(readOnly = true)
    public Preview preview(long eventId, byte[] workbook) {
        List<Row> rows = TicketWorkbook.read(workbook);
        return plan(event(eventId), rows, workbook).preview();
    }

    /** The same event lock protects holds and payment. Re-resolve every label under the hall lock. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Inventory confirm(long eventId, byte[] workbook, String token, boolean verified) {
        if (!verified || token == null || token.isBlank()) {
            throw new BusinessRuleException("Review and verify the seat labels before importing.");
        }
        List<Row> rows = TicketWorkbook.read(workbook);
        Event event = events.findByIdForUpdate(eventId)
                .orElseThrow(() -> ResourceNotFoundException.of("Event", eventId));
        Long hallId = event.getLayout().getId();
        halls.findByIdForUpdate(hallId).orElseThrow(() -> ResourceNotFoundException.of("Hall", hallId));
        var plan = plan(event, rows, workbook);
        if (!token.equals(plan.preview().previewToken())) {
            throw new ConflictException("The workbook, layout or inventory changed. Preview it again.");
        }
        try {
            stock.saveAllAndFlush(plan.assignments());
            event.setExternalSeatTickets(true);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException("An assignment is already in use. Preview the workbook again.");
        }
        return snapshot(event).inventory();
    }

    private Event event(long id) {
        return events.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Event", id));
    }

    private Snapshot snapshot(Event event) {
        var id = event.getId();
        Map<String, Target> byLabel = new LinkedHashMap<>();
        var plan = new TablePlan(event);
        Set<Long> assigned = stock.assignedSeatIds(id);
        var tableIds = stock.assignedTableIds(id);
        for (Seat seat : seats.findByLayoutIdOrderByRowIndexAscSeatNumberAsc(event.getLayout().getId())) {
            if (seat.getSection() == null || seat.getSection().getBookingMode() != SectionBookingMode.SEATED) continue;
            var owner = plan.owner(seat.getId());
            if (owner != null && owner.singlePass()) continue;
            var section = seat.getSection();
            String identity = "S:" + seat.getId() + ":" + seat.getVersion() + ":" + section.getVersion()
                    + ":" + (owner == null ? "" : owner.tableId());
            var target = new Target(seat.getId(), null, section.getId(), section.getName(),
                    identity, assigned.contains(seat.getId()));
            if (byLabel.putIfAbsent(seat.getLabel(), target) != null) {
                throw new BusinessRuleException("The hall contains ambiguous seat labels.");
            }
        }
        for (var table : plan.whole()) {
            if (!table.singlePass()) continue;
            String label = "TABLE-" + table.tableId() + " / " + table.label();
            String identity = "T:" + table.tableId() + ":" + table.guestCapacity() + ":" + table.seatIds();
            var target = new Target(null, table.tableId(), table.sectionId(), table.sectionName(),
                    identity, tableIds.contains(table.tableId()));
            if (byLabel.putIfAbsent(label, target) != null) {
                throw new BusinessRuleException("A table import label conflicts with a seat label.");
            }
        }
        List<String> missing = byLabel.entrySet().stream().filter(e -> !e.getValue().assigned())
                .map(Map.Entry::getKey).toList();
        long sold = issued.countByEventIdAndSeatIdIsNotNull(id)
                + issued.countByEventIdAndTableIdIsNotNullAndSeatIdIsNull(id);
        String blocked = null;
        if (byLabel.isEmpty()) {
            blocked = "This event has no numbered seats or table passes.";
        } else if (event.getStatus() == EventStatus.CANCELLED) {
            blocked = "This event has been cancelled.";
        } else if (!event.isExternalSeatTickets() && (sold > 0 || bookings.sumConfirmedQuantity(id) > 0
                || bookings.sumReservedQuantity(id, clock.instant()) > 0)) {
            blocked = "Switching to external tickets requires an event without sales or active holds.";
        } else if (missing.isEmpty()) {
            blocked = "All seats and table passes already have an assigned ticket.";
        }
        return new Snapshot(new Inventory(event.isExternalSeatTickets(), byLabel.size(), byLabel.size() - missing.size(),
                sold, blocked, missing), byLabel);
    }

    private Plan plan(Event event, List<Row> rows, byte[] workbook) {
        if (rows.isEmpty()) throw new BusinessRuleException("Fill in at least one ticket number.");
        var state = snapshot(event);
        var labels = duplicates(rows, Row::seatLabel);
        var numbers = duplicates(rows, r -> key(r.ticketNumber()));
        var codes = duplicates(rows, r -> key(barcode(r)));
        // Compare across events as well: the existing paid-ticket number is globally unique.
        var ticketNumbers = rows.stream().map(Row::ticketNumber).toList();
        var barcodes = rows.stream().map(TicketInventoryService::barcode).toList();
        var used = new HashSet<String>();
        stock.existingNumbers(ticketNumbers).forEach(n -> used.add(key(n)));
        issued.issuedNumbers(ticketNumbers).forEach(n -> used.add(key(n)));
        var usedCodes = new HashSet<String>();
        stock.existingBarcodes(barcodes).forEach(n -> usedCodes.add(key(n)));

        List<SeatTicketStock> assignments = new ArrayList<>();
        List<Match> matches = new ArrayList<>();
        var missing = new LinkedHashSet<>(state.inventory().missingLabels());
        for (Row row : rows) {
            var target = state.targets().get(row.seatLabel());
            String number = row.ticketNumber(), code = barcode(row);
            String error = null;
            if (target == null) error = "Seat or table label not found in this event.";
            else if (labels.contains(row.seatLabel())) error = "Duplicate seat or table label.";
            else if (target.assigned()) error = "This label already has an assigned ticket.";
            else if (!valid(number) || !valid(code)) error = "Use 1–48 printable ASCII characters without outer spaces.";
            else if (GENERATED.matcher(number).matches() || GENERATED.matcher(code).matches())
                error = "This format is reserved for generated tickets.";
            else if (numbers.contains(key(number))) error = "Duplicate ticket number.";
            else if (codes.contains(key(code))) error = "Duplicate barcode.";
            else if (used.contains(key(number))) error = "Ticket number is already in use.";
            else if (usedCodes.contains(key(code))) error = "Barcode is already in use.";
            if (error == null) {
                assignments.add(target.assign(event.getId(), number, code));
                missing.remove(row.seatLabel());
            }
            matches.add(new Match(row.rowNumber(), row.seatLabel(), number,
                    target == null ? null : target.sectionName(),
                    target == null ? null : target.sectionId(), error));
        }
        boolean ready = state.inventory().blockReason() == null && assignments.size() == rows.size();
        return new Plan(new Preview(state.inventory(), matches, assignments.size(), List.copyOf(missing),
                ready ? fingerprint(event, state, workbook) : null), assignments);
    }

    private static final Pattern GENERATED = Pattern.compile("TKT-[0-9]+-[0-9]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern PRINTABLE = Pattern.compile("[ -~]{1,48}");
    private static boolean valid(String s) {
        return PRINTABLE.matcher(s).matches() && s.equals(s.trim());
    }
    private static String barcode(Row row) {
        return row.barcode() == null ? row.ticketNumber() : row.barcode();
    }
    private static String key(String value) {
        return value.toUpperCase(Locale.ROOT);
    }
    private static Set<String> duplicates(List<Row> rows, Function<Row,String> key) {
        Set<String> seen = new HashSet<>(), repeated = new HashSet<>();
        for (Row row : rows) {
            String value = key.apply(row);
            if (!seen.add(value)) repeated.add(value);
        }
        return repeated;
    }

    // The authenticated admin session holds the receipt. This digest binds the exact bytes to
    // the reviewed event and physical seats, even when a replacement seat reuses a label.
    private static String fingerprint(Event event, Snapshot state, byte[] file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder input = new StringBuilder().append(event.getId()).append(':')
                    .append(event.getLayout().getId()).append(':').append(event.isExternalSeatTickets());
            new TreeMap<>(state.targets()).forEach((label, target) -> input
                    .append('|').append(target.identity()).append(':').append(target.sectionId())
                    .append(':').append(target.assigned()).append(':').append(label.length()).append(':').append(label));
            digest.update(input.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest(file));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
