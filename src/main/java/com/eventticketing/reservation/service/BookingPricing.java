package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventPricing;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.dto.TableOffer;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.reservation.domain.Booking;
import com.eventticketing.reservation.domain.BookingGaLine;
import com.eventticketing.reservation.domain.BookingSeat;
import com.eventticketing.reservation.domain.BookingSeatStatus;
import com.eventticketing.reservation.domain.BookingTable;

import java.math.BigDecimal;

/** Snapshot prices only for new lines. Recalculate using the prices held on existing lines. */
final class BookingPricing {
    private BookingPricing() {}

    static BookingSeat newSeatLine(Event event, Seat seat, TableOffer owner) {
        BookingSeat line = new BookingSeat();
        line.setEvent(event);
        line.setSeat(seat);
        applySectionSnapshot(line, seat.getSection());
        line.setTableId(owner == null ? null : owner.tableId());
        line.setPrice(owner == null ? seatPrice(event, seat) : BigDecimal.ZERO);
        line.setServiceFeePerTicket(owner == null ? serviceFee(seat.getSection()) : BigDecimal.ZERO);
        line.setStatus(BookingSeatStatus.HELD);
        return line;
    }

    static BookingGaLine newGaLine(Event event, Section section, int quantity) {
        BigDecimal price = resolveSectionPrice(event, section);
        if (price == null) {
            throw new BusinessRuleException("No price configured for section '" + section.getName() + "'.");
        }
        BookingGaLine line = new BookingGaLine();
        line.setEvent(event);
        line.setSection(section);
        line.setSectionName(section.getName());
        line.setUnitPrice(price);
        line.setServiceFeePerTicket(serviceFee(section));
        line.setQuantity(quantity);
        return line;
    }

    static BigDecimal serviceFee(Section section) {
        var configured = section == null ? null : section.getServiceFeePerTicket();
        return configured == null ? BigDecimal.ONE : configured;
    }

    /** Derives quantity and total from the held seats and GA lines. */
    static void recalculateTotals(Booking booking) {
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal fees = BigDecimal.ZERO;
        int quantity = 0;
        for (BookingTable table : booking.heldTables()) {
            total = total.add(table.getPrice());
            fees = fees.add(table.getServiceFee());
            quantity += table.getGuestCapacity();
        }
        for (BookingSeat seat : booking.heldSeats()) {
            if (seat.getTableId() != null) continue;
            total = total.add(seat.getPrice());
            fees = fees.add(seat.getServiceFeePerTicket());
            quantity++;
        }
        for (BookingGaLine line : booking.getGaLines()) {
            total = total.add(line.lineTotal());
            fees = fees.add(line.getServiceFeePerTicket().multiply(BigDecimal.valueOf(line.getQuantity())));
            quantity += line.getQuantity();
        }
        booking.setQuantity(quantity);
        booking.setServiceFee(fees);
        booking.setTotalAmount(total.add(fees));
    }

    /**
     * Resolves the price for a seat from its section. Every bookable seat must belong to one.
     */
    private static BigDecimal seatPrice(Event event, Seat seat) {
        if (seat.getSection() == null) {
            throw new BusinessRuleException(
                    "Seat '" + seat.getLabel() + "' is not assigned to a section.");
        }
        BigDecimal sectionPrice = resolveSectionPrice(event, seat.getSection());
        if (sectionPrice != null) {
            return sectionPrice;
        }
        throw new BusinessRuleException(
                "No price configured for section '" + seat.getSection().getName() + "'.");
    }

    /**
     * The event's price for a section. Prices belong to the event, never to the hall, so an event
     * that has no price line for a section simply has no price for it (publishing is what enforces
     * that every section is priced).
     */
    static BigDecimal resolveSectionPrice(Event event, Section section) {
        if (section == null) {
            return null;
        }
        for (EventPricing p : event.getPricing()) {
            if (p.getSection() != null && p.getSection().getId().equals(section.getId())) {
                return p.getPrice();
            }
        }
        return null;
    }

    private static void applySectionSnapshot(BookingSeat bookingSeat, Section section) {
        if (section == null) {
            return;
        }
        bookingSeat.setSectionId(section.getId());
        bookingSeat.setSectionName(section.getName());
    }
}
