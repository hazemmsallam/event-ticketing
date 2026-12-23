package com.eventticketing.reservation.dto;

import com.eventticketing.reservation.domain.BookingTable;
import com.eventticketing.reservation.domain.BookingSeat;
import com.eventticketing.reservation.domain.BookingSeatStatus;

import java.math.BigDecimal;
import java.util.List;

public record BookingTableResponse(Long tableId, Long sectionId, String sectionName, String label,
                                   int guestCapacity, List<Long> seatIds, String sellingMode, String ticketMode,
                                   BigDecimal price, BigDecimal serviceFee) {
    static BookingTableResponse from(BookingTable line) {
        var members = line.getBooking().getBookingSeats().stream()
                .filter(bs -> bs.getStatus() != BookingSeatStatus.RELEASED && line.getTableId().equals(bs.getTableId()))
                .map(BookingSeat::getSeat).map(s -> s.getId()).sorted().toList();
        return new BookingTableResponse(line.getTableId(), line.getSectionId(), line.getSectionName(),
                line.getTableLabel(), line.getGuestCapacity(), members, "WHOLE_TABLE", line.getTicketMode(),
                line.getPrice(), line.getServiceFee());
    }
}
