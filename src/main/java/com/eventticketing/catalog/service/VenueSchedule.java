package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Set;

/** A physical venue has a single calendar across all its layouts. */
@Component
@lombok.RequiredArgsConstructor
final class VenueSchedule {
    private static final Set<EventStatus> OCCUPIED = Set.of(EventStatus.PUBLISHED, EventStatus.SOLD_OUT);
    private final HallLayoutRepository layouts;
    private final EventRepository events;

    void checkStatusChange(Event event, EventStatus target) {
        if (!OCCUPIED.contains(event.getStatus()) && OCCUPIED.contains(target)) {
            requireFree(event, event.getStartAt(), event.getEndAt());
        }
    }

    void checkTimeChange(Event event, Instant startAt, Instant endAt) {
        if (OCCUPIED.contains(event.getStatus())
                && (!event.getStartAt().equals(startAt) || !event.getEndAt().equals(endAt))) {
            requireFree(event, startAt, endAt);
        }
    }

    private void requireFree(Event event, Instant startAt, Instant endAt) {
        // The caller already holds the event lock. Serialize decisions on the venue,
        // then read committed times without taking a second event lock in reverse order.
        Long venueId = event.getLayout().venue().getId();
        layouts.lockVenueSchedule(venueId)
                .orElseThrow(() -> ResourceNotFoundException.of("Hall", venueId));
        events.conflictingEvent(venueId, event.getId(), OCCUPIED, startAt, endAt).ifPresent(id -> {
            throw new ConflictException("This hall is already scheduled for event #" + id
                    + " at this time. Choose another time or hall.");
        });
    }
}
