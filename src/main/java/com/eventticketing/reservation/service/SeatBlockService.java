package com.eventticketing.reservation.service;

import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.service.TablePlan;
import com.eventticketing.common.exception.*;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.*;

/** Closing seats and creating a hold serialize on the same event lock. */
@Service
@lombok.RequiredArgsConstructor
public class SeatBlockService {
    private final EventRepository events;
    private final BookingSeatRepository bookings;
    private final Clock clock;

    public record Item(long id, String label, String row, Long sectionId, String section,
                       String block, String blockName, boolean blocked, boolean occupied) {}
    public record Plan(String name, List<Item> seats) {}
    public record Change(Set<Long> seatIds, Boolean blocked) {}

    @Transactional(readOnly = true)
    public Plan list(Long id) {
        var event = events.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Event",id));
        var occupied = bookings.occupiedSeatIds(List.of(id),clock.instant());
        var tables = new TablePlan(event);
        var seats = event.getLayout().getSeats().stream().filter(s -> tables.individual(s.getId()))
                .map(s -> new Item(s.getId(),s.getLabel(),s.getRowLabel(),
                        s.getSection()==null?null:s.getSection().getId(),
                        s.getSection()==null?"—":s.getSection().getName(),s.getStandKey(),
                        s.getStandKey()==null?"—":s.getSurface().getName(),
                        event.getBlockedSeatIds().contains(s.getId()),occupied.contains(s.getId()))).toList();
        return new Plan(event.getName(),seats);
    }

    @Transactional
    public int update(Long id, Change change) {
        var ids = change.seatIds();
        if (change.blocked()==null || ids==null || ids.isEmpty() || ids.size()>50000)
            throw new BusinessRuleException("Select seats first.");
        var event = events.findByIdForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Event",id));
        var tables = new TablePlan(event);
        if (event.getLayout().getSeats().stream().filter(s -> ids.contains(s.getId()) && tables.individual(s.getId())).count()!=ids.size())
            throw new BusinessRuleException("Seats changed. Refresh the page.");
        if (change.blocked() && !Collections.disjoint(ids,bookings.occupiedSeatIds(List.of(id),clock.instant())))
            throw new ConflictException("Some seats were just booked. Refresh the page.");
        var blocked = event.getBlockedSeatIds();
        int before = blocked.size();
        if (change.blocked()) blocked.addAll(ids);
        else blocked.removeAll(ids);
        return Math.abs(blocked.size()-before);
    }
}
