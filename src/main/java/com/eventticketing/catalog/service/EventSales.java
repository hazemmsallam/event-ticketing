package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.dto.PricingResponse;
import com.eventticketing.reservation.dto.TableAvailability;

import java.time.Instant;
import java.util.List;

/** The operations the catalog needs under the current event transaction. */
public interface EventSales {
    record Snapshot(List<PricingResponse> pricing, List<TableAvailability> tables) {}

    boolean hasOrders(Long eventId, Instant now);
    boolean hasLinkedTickets(Long eventId);
    void capHolds(Long eventId, Instant cutoff, Instant now);
    void releaseCancelledEventHolds(Event event);
    int limitFor(Event event);
    Snapshot snapshot(Event event, Instant now);
}
