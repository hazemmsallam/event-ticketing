package com.eventticketing.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.math.BigDecimal;

@Embeddable
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class EventTableOverride {
    @Column(name = "table_id", nullable = false)
    private Long tableId;
    @Column(name = "selling_mode", nullable = false, length = 24)
    private String sellingMode;
    @Column(name = "ticket_mode", nullable = false, length = 16)
    private String ticketMode;
    @Column(precision = 12, scale = 2)
    private BigDecimal price;
}
