package com.eventticketing.catalog.dto;

import java.math.BigDecimal;
import java.util.List;

/** Prices and fees for the complete sellable unit; never multiply them by the chair count again. */
public record TableOffer(Long tableId, Long sectionId, String sectionName, String label,
                         int guestCapacity, List<Long> seatIds, String sellingMode, String ticketMode,
                         BigDecimal price, BigDecimal serviceFee, boolean overridden, BigDecimal priceOverride) {
    public boolean whole() { return "WHOLE_TABLE".equals(sellingMode); }
    public boolean singlePass() { return "PER_TABLE".equals(ticketMode); }
}
