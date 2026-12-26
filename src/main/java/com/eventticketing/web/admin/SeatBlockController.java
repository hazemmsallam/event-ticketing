package com.eventticketing.web.admin;

import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.service.TablePlan;
import com.eventticketing.common.exception.*;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.Clock;
import java.util.*;

@RestController
@RequestMapping("/api/admin/events/{id}/seat-blocks")
public class SeatBlockController {
    private final EventRepository events;
    private final BookingSeatRepository bookings;
    private final Clock clock;
    private final String key;

    public SeatBlockController(EventRepository events, BookingSeatRepository bookings, Clock clock,
            @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.events = events;
        this.bookings = bookings;
        this.clock = clock;
        this.key = key;
    }

    public record Item(long id, String label, String row, Long sectionId, String section,
                       String block, String blockName, boolean blocked, boolean occupied) {}
    public record Plan(String name, List<Item> seats) {}
    public record Change(Set<Long> seatIds, Boolean blocked) {}

    private void authorize(String supplied) {
        if (!AdminAccess.allowed(key, supplied)) throw new UnauthorizedException("Administrator access required.");
    }

    @GetMapping
    @Transactional(readOnly=true)
    public Plan list(@PathVariable Long id, @RequestHeader(value="X-Admin-Key",required=false) String supplied) {
        authorize(supplied);
        var event = events.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Event",id));
        var occupied = bookings.occupiedSeatIds(List.of(id),clock.instant());
        var tables = new TablePlan(event);
        var seats = event.getHall().getSeats().stream().filter(s -> tables.individual(s.getId()))
                .map(s -> new Item(s.getId(),s.getLabel(),s.getRowLabel(),
                        s.getSection()==null?null:s.getSection().getId(),
                        s.getSection()==null?"—":s.getSection().getName(),s.getStandKey(),
                        s.getStandKey()==null?"—":s.getSurface().getName(),
                        event.getBlockedSeatIds().contains(s.getId()),occupied.contains(s.getId()))).toList();
        return new Plan(event.getName(),seats);
    }

    @PutMapping
    @Transactional
    public int update(@PathVariable Long id, @RequestHeader(value="X-Admin-Key",required=false) String supplied,
                      @RequestBody Change change) {
        authorize(supplied);
        var ids = change.seatIds();
        if (change.blocked()==null || ids==null || ids.isEmpty() || ids.size()>50000)
            throw new BusinessRuleException("Select seats first.");
        var event = events.findByIdForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Event",id));
        var tables = new TablePlan(event);
        if (event.getHall().getSeats().stream().filter(s -> ids.contains(s.getId()) && tables.individual(s.getId())).count()!=ids.size())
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
