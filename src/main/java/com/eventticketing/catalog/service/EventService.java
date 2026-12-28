package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.EventTableOverride;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Organizer;
import com.eventticketing.catalog.dto.CreateEventRequest;
import com.eventticketing.catalog.dto.EventResponse;
import com.eventticketing.catalog.dto.EventSummaryResponse;
import com.eventticketing.catalog.dto.SetEventPricingRequest;
import com.eventticketing.catalog.dto.SetTableOffersRequest;
import com.eventticketing.catalog.dto.TableOffer;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@lombok.RequiredArgsConstructor
public class EventService {

    private final EventRepository eventRepository;
    private final OrganizerService organizerService;
    private final HallService hallService;
    private final VenueSchedule schedule;

    private final EventSales sales;
    private final Clock clock;

    @Transactional
    public EventResponse create(CreateEventRequest request) {
        if (!request.endAt().isAfter(request.startAt())) {
            throw new BusinessRuleException("Event endAt must be after startAt.");
        }
        Organizer organizer = organizerService.getEntity(request.organizerId());
        HallLayout hall = hallService.resolveEventLayout(request.hallId(), request.layoutId(), null);

        Event event = new Event();
        event.setName(request.name());
        event.setDescription(request.description());
        event.setCategory(request.category());
        applyContentFields(event, request);
        if (request.seatMap3d() != null) {
            event.setSeatMap3d(request.seatMap3d());
        }
        if (request.allowViewSwitch() != null) {
            event.setAllowViewSwitch(request.allowViewSwitch());
        }
        if (request.maxTicketsPerBooking() != null) {
            event.setMaxTicketsPerBooking(request.maxTicketsPerBooking());
        }
        event.setStartAt(request.startAt());
        event.setEndAt(request.endAt());
        event.setOrganizer(organizer);
        event.setLayout(hall);
        event.setStatus(EventStatus.DRAFT);

        return toResponse(eventRepository.save(event));
    }

    // The conflict query must see the publisher that committed while we waited for the venue.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public EventResponse update(Long id, CreateEventRequest request) {
        Event event = lockEvent(id);
        if (!request.endAt().isAfter(request.startAt())) {
            throw new BusinessRuleException("Event endAt must be after startAt.");
        }
        Organizer organizer = organizerService.getEntity(request.organizerId());
        HallLayout hall = hallService.resolveEventLayout(request.hallId(), request.layoutId(), event.getLayout());

        boolean changingHall = !hall.getId().equals(event.getLayout().getId());
        if (changingHall) {
            // Recheck under the same event lock used by imports and reservations.
            String reason = layoutChangeBlock(event);
            if (reason != null) throw new BusinessRuleException(reason);
        }
        schedule.checkTimeChange(event, request.startAt(), request.endAt());
        event.setName(request.name());
        event.setDescription(request.description());
        event.setCategory(request.category());
        applyContentFields(event, request);
        if (request.seatMap3d() != null) {
            event.setSeatMap3d(request.seatMap3d());
        }
        if (request.allowViewSwitch() != null) {
            event.setAllowViewSwitch(request.allowViewSwitch());
        }
        if (request.maxTicketsPerBooking() != null) {
            event.setMaxTicketsPerBooking(request.maxTicketsPerBooking());
        }
        if (!event.getEndAt().equals(request.endAt())) {
            var cutoff = request.endAt().isBefore(event.getEndAt()) ? request.endAt() : event.getEndAt();
            sales.capHolds(id, cutoff, clock.instant());
        }
        event.setStartAt(request.startAt());
        event.setEndAt(request.endAt());
        event.setOrganizer(organizer);
        if (changingHall) {
            // Even a clone has its own section and table IDs.
            event.setLayout(hall);
            event.clearPricing();
            event.getTableOverrides().clear();
        }
        if (event.getStatus() == EventStatus.PUBLISHED) requireTablesWithinLimit(event);
        return toResponse(event);
    }

    @Transactional
    public void delete(Long id) {
        Event event = getEntity(id);
        if (event.isExternalSeatTickets()) {
            throw new BusinessRuleException("Cannot delete an event with imported tickets.");
        }
        eventRepository.delete(event);
    }

    @Transactional
    public List<TableOffer> setTables(Long eventId, SetTableOffersRequest request) {
        Event event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> ResourceNotFoundException.of("Event", eventId));
        if (event.getStatus() != EventStatus.DRAFT || event.isExternalSeatTickets()
                || sales.hasOrders(eventId, clock.instant())) {
            throw new BusinessRuleException("Edit table sales in a draft before importing tickets or taking bookings.");
        }
        var known = new TablePlan(event).all().stream().map(TableOffer::tableId).collect(Collectors.toSet());
        event.getTableOverrides().clear();
        for (var item : request.tables()) {
            if (!known.remove(item.tableId())) {
                throw new BusinessRuleException("Duplicate or unknown table in this hall.");
            }
            event.getTableOverrides().add(new EventTableOverride(item.tableId(), item.sellingMode(),
                    item.ticketMode(), item.price()));
        }
        return new TablePlan(event).all();
    }

    @Transactional(readOnly = true)
    public List<TableOffer> tables(Long eventId) {
        return new TablePlan(getEntity(eventId)).all();
    }

    @Transactional
    public EventResponse setPricing(Long eventId, SetEventPricingRequest request) {
        Event event = lockEvent(eventId);
        EventPricingPolicy.replace(event, request);
        if (event.getStatus() == EventStatus.PUBLISHED) EventPricingPolicy.requirePricingComplete(event);
        return toResponse(event);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public EventResponse updateStatus(Long eventId, EventStatus target) {
        Event event = lockEvent(eventId);
        EventStatus current = event.getStatus();

        if (current == target) {
            return toResponse(event);
        }
        if (current == EventStatus.CANCELLED) {
            throw new BusinessRuleException("A cancelled event cannot change status.");
        }
        if (target == EventStatus.PUBLISHED) {
            EventPricingPolicy.requirePricingComplete(event);
            requireTablesWithinLimit(event);
        }
        schedule.checkStatusChange(event, target);
        event.setStatus(target);
        if (target == EventStatus.CANCELLED) sales.releaseCancelledEventHolds(event);
        return toResponse(event);
    }

    /** Poster, tagline, featured flag and the tag set, all optional on write. */
    private void applyContentFields(Event event, CreateEventRequest request) {
        event.setImageUrl(trimToNull(request.imageUrl()));
        event.setTagline(trimToNull(request.tagline()));
        event.setFeatured(Boolean.TRUE.equals(request.featured()));

        Set<String> tags = new LinkedHashSet<>();
        if (request.tags() != null) {
            for (String raw : request.tags()) {
                String tag = trimToNull(raw);
                if (tag != null) {
                    tags.add(tag);
                }
            }
        }
        event.getTags().clear();
        event.getTags().addAll(tags);
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    @Transactional(readOnly = true)
    public List<EventSummaryResponse> listAvailable() {
        return eventRepository.findByStatusInAndEndAtAfterOrderByStartAtAsc(
                        List.of(EventStatus.PUBLISHED, EventStatus.SOLD_OUT), clock.instant()).stream()
                .map(EventSummaryResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<EventSummaryResponse> listAll() {
        return eventRepository.findAll().stream().map(EventSummaryResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public EventResponse get(Long id) {
        return toResponse(getEntity(id));
    }

    @Transactional(readOnly = true)
    public Event getEntity(Long id) {
        return eventRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Event", id));
    }

    private Event lockEvent(Long id) {
        return eventRepository.findByIdForUpdate(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Event", id));
    }

    private String layoutChangeBlock(Event event) {
        if (event.getStatus() != EventStatus.DRAFT) {
            return "Only drafts can switch halls or layouts.";
        }
        Long id = event.getId();
        if (sales.hasOrders(id, clock.instant())) {
            return "This layout has confirmed bookings or active holds. Keep the current hall and layout.";
        }
        // Imported-ticket mode can outlive the stock. Keep the mode when the draft moves.
        if (sales.hasLinkedTickets(id)) {
            return "Tickets are assigned or issued for this layout. Keep it or create a new event for a different layout.";
        }
        return null;
    }

    private void requireTablesWithinLimit(Event event) {
        if (new TablePlan(event).whole().stream().anyMatch(t -> t.guestCapacity() > sales.limitFor(event))) {
            throw new BusinessRuleException("A whole table exceeds this event's guest limit. Raise the limit or change the table.");
        }
    }

    private EventResponse toResponse(Event event) {
        var now = clock.instant();
        var snapshot = sales.snapshot(event, now);
        var layoutEdit = event.getStatus() == EventStatus.DRAFT
                ? new EventResponse.LayoutEdit(layoutChangeBlock(event), event.isExternalSeatTickets(),
                        event.getTableOverrides().size()) : null;
        return EventResponse.from(event, snapshot.pricing(), sales.limitFor(event), snapshot.tables(), layoutEdit);
    }
}
