package com.eventticketing.reservation.service;

import com.eventticketing.reservation.domain.Booking;
import com.eventticketing.reservation.domain.BookingGaLine;
import com.eventticketing.reservation.domain.BookingSeat;
import com.eventticketing.reservation.domain.BookingSeatStatus;
import com.eventticketing.reservation.domain.BookingTable;
import com.eventticketing.reservation.domain.SeatTicketStock;
import com.eventticketing.reservation.domain.Ticket;
import lombok.RequiredArgsConstructor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Issues tickets in the same transaction as confirmation. Only confirmed items are included. */
@RequiredArgsConstructor
final class TicketIssuer {
    private final TicketStock ticketStock;

    /**
     * One pass per whole table or one ticket per chair, plus the GA quantities.
     * Idempotent — a booking that already has
     * tickets is left untouched.
     */
    void generateTickets(Booking booking) {
        if (!booking.getTickets().isEmpty()) {
            return;
        }
        Long eventId = booking.getEvent().getId();
        int seq = 1;
        Map<Long, BookingTable> tables = booking.getTables().stream()
                .filter(t -> t.getStatus() == BookingSeatStatus.BOOKED)
                .collect(Collectors.toMap(BookingTable::getTableId, Function.identity(), (a, b) -> {
                    throw new IllegalStateException("Duplicate table in booking");
                }, LinkedHashMap::new));
        var passes = tables.values().stream().filter(BookingTable::singlePass).toList();
        var tableStock = ticketStock.requireTableStock(booking.getEvent(), passes.stream()
                .map(BookingTable::getTableId).collect(Collectors.toSet()));
        for (var pass : passes) {
            Ticket ticket = new Ticket();
            ticket.setEventId(eventId);
            ticket.setTableId(pass.getTableId());
            ticket.setTableLabel(pass.getTableLabel());
            ticket.setGuestCount(pass.getGuestCapacity());
            ticket.setSectionId(pass.getSectionId());
            ticket.setSectionName(pass.getSectionName());
            assignNumber(ticket, tableStock.get(pass.getTableId()), booking.getId(), seq++);
            booking.addTicket(ticket);
        }
        List<BookingSeat> booked = booking.getBookingSeats().stream()
                .filter(bs -> bs.getStatus() == BookingSeatStatus.BOOKED)
                .filter(bs -> bs.getTableId() == null || !tables.get(bs.getTableId()).singlePass())
                .toList();
        var stock = ticketStock.requireStock(booking.getEvent(), booked.stream()
                .map(bs -> bs.getSeat().getId()).collect(Collectors.toSet()));
        for (BookingSeat bs : booked) {
            Ticket ticket = new Ticket();
            ticket.setEventId(eventId);
            ticket.setSeatId(bs.getSeat().getId());
            ticket.setSeatLabel(bs.getSeat().getLabel());
            ticket.setSectionId(bs.getSectionId());
            ticket.setSectionName(bs.getSectionName());
            if (bs.getTableId() != null) {
                ticket.setTableId(bs.getTableId());
                ticket.setTableLabel(tables.get(bs.getTableId()).getTableLabel());
            }
            assignNumber(ticket, stock.get(ticket.getSeatId()), booking.getId(), seq++);
            booking.addTicket(ticket);
        }
        for (BookingGaLine line : booking.getGaLines()) {
            for (int i = 0; i < line.getQuantity(); i++) {
                Ticket ticket = new Ticket();
                ticket.setEventId(eventId);
                ticket.setSectionId(line.getSection() == null ? null : line.getSection().getId());
                ticket.setSectionName(line.getSectionName());
                ticket.setTicketNumber(ticketNumber(booking.getId(), seq++));
                booking.addTicket(ticket);
            }
        }
    }

    private void assignNumber(Ticket ticket, SeatTicketStock stock, Long bookingId, int seq) {
        ticket.setTicketNumber(stock == null ? ticketNumber(bookingId, seq) : stock.getTicketNumber());
        if (stock != null && !stock.getBarcode().equals(stock.getTicketNumber())) {
            ticket.setBarcode(stock.getBarcode());
        }
    }

    private String ticketNumber(Long bookingId, int seq) {
        return "TKT-%d-%03d".formatted(bookingId, seq);
    }
}
