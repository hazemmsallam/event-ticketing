package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.service.LayoutSales;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import com.eventticketing.reservation.repository.SeatTicketStockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class LayoutSalesAdapter implements LayoutSales {
    private final BookingRepository bookings;
    private final BookingSeatRepository seats;
    private final SeatTicketStockRepository stock;
    private final ReservationProperties policy;

    @Override
    public Set<Long> assignedSeats(Long layoutId) {
        return stock.protectedSeatIds(layoutId);
    }

    @Override
    public List<Long> bookedSections(List<Long> sectionIds) {
        return bookings.findBookedSectionIds(sectionIds);
    }

    @Override
    public List<Long> bookedSeats(List<Long> seatIds) {
        return seats.findBookedSeatIds(seatIds);
    }

    @Override
    public long occupied(Long eventId, Long sectionId, Instant now) {
        return bookings.sumConfirmedQuantityBySection(eventId, sectionId)
                + bookings.sumReservedQuantityBySection(eventId, sectionId, now);
    }

    @Override
    public boolean hasOrders(Long eventId, Instant now) {
        return bookings.sumConfirmedQuantity(eventId) > 0 || bookings.sumReservedQuantity(eventId, now) > 0;
    }

    @Override
    public TableUse tableUse(List<Long> ids, Instant now) {
        var occupiedTables = bookings.occupiedTableIds(ids, now);
        var occupiedSeats = seats.occupiedSeatIds(ids, now);
        Set<Long> importedTables = new HashSet<>();
        for (Long id : ids) importedTables.addAll(stock.assignedTableIds(id));
        return new TableUse(occupiedTables, occupiedSeats, importedTables);
    }

    @Override
    public int limitFor(Event event) {
        return policy.limitFor(event);
    }
}
