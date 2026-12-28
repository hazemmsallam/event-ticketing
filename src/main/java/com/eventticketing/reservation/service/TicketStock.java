package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.reservation.domain.Booking;
import com.eventticketing.reservation.domain.BookingTable;
import com.eventticketing.reservation.domain.SeatTicketStock;
import com.eventticketing.reservation.repository.SeatTicketStockRepository;
import lombok.RequiredArgsConstructor;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Checks imported barcode targets without issuing tickets or modifying availability. */
@RequiredArgsConstructor
final class TicketStock {
    private final SeatTicketStockRepository ticketStock;

    void verifyHold(Booking booking) {
        // Check the exact barcode targets before calling the payment provider. A chair
        // physically locked by a group pass has no separate ticket in the workbook.
        var groupPasses = booking.heldTables().stream().filter(BookingTable::singlePass)
                .map(BookingTable::getTableId).collect(Collectors.toSet());
        requireTableStock(booking.getEvent(), groupPasses);
        requireStock(booking.getEvent(), booking.heldSeats().stream()
                .filter(line -> line.getTableId() == null || !groupPasses.contains(line.getTableId()))
                .map(line -> line.getSeat().getId()).collect(Collectors.toSet()));
    }

    Map<Long, SeatTicketStock> requireTableStock(Event event, Set<Long> tableIds) {
        if (!event.isExternalSeatTickets() || tableIds.isEmpty()) return Map.of();
        var stock = ticketStock.findByEventIdAndTableIdIn(event.getId(), tableIds).stream()
                .collect(Collectors.toMap(SeatTicketStock::getTableId, Function.identity()));
        if (!stock.keySet().containsAll(tableIds)) {
            throw new ConflictException("One or more tables have no assigned ticket.");
        }
        return stock;
    }

    Set<Long> stockedSeats(Event event) {
        return event.isExternalSeatTickets() ? ticketStock.assignedSeatIds(event.getId()) : Set.of();
    }

    /** A missing external ticket is never substituted with a generated one. */
    Map<Long, SeatTicketStock> requireStock(Event event, Set<Long> ids) {
        if (!event.isExternalSeatTickets() || ids.isEmpty()) return Map.of();
        var stock = ticketStock.findByEventIdAndSeatIdIn(event.getId(), ids).stream()
                .collect(Collectors.toMap(SeatTicketStock::getSeatId, Function.identity()));
        if (!stock.keySet().containsAll(ids)) {
            throw new ConflictException("One or more seats have no assigned ticket. Please choose other seats.");
        }
        return stock;
    }
}
