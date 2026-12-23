package com.eventticketing.reservation.domain;

import com.eventticketing.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Immutable assignment. Holds are tracked by booking_seat, issuance by ticket. */
@Entity
@Table(name = "seat_ticket_stock")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SeatTicketStock extends BaseEntity {
    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "seat_id")
    private Long seatId;

    @Column(name = "table_id")
    private Long tableId;

    public static SeatTicketStock forTable(Long eventId, Long tableId, String ticketNumber, String barcode) {
        var stock = new SeatTicketStock(eventId, null, ticketNumber, barcode);
        stock.tableId = java.util.Objects.requireNonNull(tableId);
        return stock;
    }

    @Column(name = "ticket_number", nullable = false, length = 48)
    private String ticketNumber;

    @Column(name = "barcode", nullable = false, length = 48)
    private String barcode;

    public SeatTicketStock(Long eventId, Long seatId, String ticketNumber, String barcode) {
        this.eventId = eventId;
        this.seatId = seatId;
        this.ticketNumber = ticketNumber;
        this.barcode = barcode;
    }
}
