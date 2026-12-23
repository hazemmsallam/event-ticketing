package com.eventticketing.reservation.domain;

import com.eventticketing.common.domain.BaseEntity;
import com.eventticketing.catalog.dto.TableOffer;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Entity
@Table(name = "booking_table")
@Getter
@NoArgsConstructor
public class BookingTable extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;
    private Long eventId;
    private Long tableId;
    @Column(length = 80)
    private String tableLabel;
    private Long sectionId;
    @Column(length = 120)
    private String sectionName;
    private int guestCapacity;
    @Column(length = 16)
    private String ticketMode;
    @Column(precision = 12, scale = 2)
    private BigDecimal price;
    @Column(precision = 12, scale = 2)
    private BigDecimal serviceFee;
    @Setter
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private BookingSeatStatus status;

    public BookingTable(Booking booking, TableOffer offer) {
        this.booking = booking;
        eventId = booking.getEvent().getId();
        tableId = offer.tableId();
        tableLabel = offer.label();
        sectionId = offer.sectionId();
        sectionName = offer.sectionName();
        guestCapacity = offer.guestCapacity();
        ticketMode = offer.ticketMode();
        price = offer.price();
        serviceFee = offer.serviceFee();
        status = BookingSeatStatus.HELD;
    }

    public boolean singlePass() {
        return "PER_TABLE".equals(ticketMode);
    }
}
