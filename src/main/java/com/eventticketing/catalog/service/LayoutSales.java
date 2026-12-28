package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Sales data required for a single layout edit, read under the caller’s locks. */
public interface LayoutSales {
    record TableUse(Set<Long> occupiedTables, Set<Long> occupiedSeats, Set<Long> importedTables) {}

    Set<Long> assignedSeats(Long layoutId);
    List<Long> bookedSections(List<Long> sectionIds);
    List<Long> bookedSeats(List<Long> seatIds);
    long occupied(Long eventId, Long sectionId, Instant now);
    boolean hasOrders(Long eventId, Instant now);
    TableUse tableUse(List<Long> eventIds, Instant now);
    int limitFor(Event event);
}
