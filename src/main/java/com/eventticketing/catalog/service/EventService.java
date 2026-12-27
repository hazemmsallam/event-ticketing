package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventPricing;
import com.eventticketing.catalog.domain.EventTableOverride;
import com.eventticketing.catalog.dto.SetTableOffersRequest;
import com.eventticketing.catalog.dto.TableOffer;
import com.eventticketing.reservation.service.ReservationService;
import com.eventticketing.reservation.service.TicketInventoryService;
import com.eventticketing.reservation.dto.SectionAvailabilityResponse;
import com.eventticketing.reservation.dto.EventSeatMapResponse;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.Hall;
import com.eventticketing.catalog.domain.Organizer;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.dto.CreateEventRequest;
import com.eventticketing.catalog.dto.EventResponse;
import com.eventticketing.catalog.dto.EventSummaryResponse;
import com.eventticketing.catalog.dto.PricingItem;
import com.eventticketing.catalog.dto.PricingResponse;
import com.eventticketing.catalog.dto.SetEventPricingRequest;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import com.eventticketing.catalog.repository.SeatRepository;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.config.ReservationProperties;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class EventService {

    private final EventRepository eventRepository;
    private final OrganizerService organizerService;
    private final HallService hallService;

    private final ReservationProperties policy;
    private final SeatRepository seats;
    private final BookingRepository bookings;
    private final Clock clock;
    private final ReservationService reservations;
    private final TicketInventoryService inventory;

    public EventService(EventRepository eventRepository,
                        OrganizerService organizerService,
                        HallService hallService, ReservationProperties policy,
                        SeatRepository seats, BookingRepository bookings, Clock clock, ReservationService reservations,
                        TicketInventoryService inventory) {
        this.inventory = inventory;
        this.reservations = reservations;
        this.policy = policy;
        this.seats = seats;
        this.bookings = bookings;
        this.clock = clock;
        this.eventRepository = eventRepository;
        this.organizerService = organizerService;
        this.hallService = hallService;
    }

    @Transactional
    public EventResponse create(CreateEventRequest request) {
        if (!request.endAt().isAfter(request.startAt())) {
            throw new BusinessRuleException("Event endAt must be after startAt.");
        }
        Organizer organizer = organizerService.getEntity(request.organizerId());
        Hall hall = hallService.resolveEventLayout(request.hallId(), request.layoutId(), null);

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
        event.setHall(hall);
        event.setStatus(EventStatus.DRAFT);

        return toResponse(eventRepository.save(event));
    }

    @Transactional
    public EventResponse update(Long id, CreateEventRequest request) {
        Event event = lockEvent(id);
        if (!request.endAt().isAfter(request.startAt())) {
            throw new BusinessRuleException("Event endAt must be after startAt.");
        }
        Organizer organizer = organizerService.getEntity(request.organizerId());
        Hall hall = hallService.resolveEventLayout(request.hallId(), request.layoutId(), event.getHall());

        boolean changingHall = !hall.getId().equals(event.getHall().getId());
        if (changingHall) {
            // Recheck under the same event lock used by imports and reservations.
            String reason = layoutChangeBlock(event);
            if (reason != null) throw new BusinessRuleException(reason);
        }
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
            bookings.capPendingHolds(id, cutoff, clock.instant());
        }
        event.setStartAt(request.startAt());
        event.setEndAt(request.endAt());
        event.setOrganizer(organizer);
        if (changingHall) {
            // Even a clone has its own section and table IDs.
            event.setHall(hall);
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
                || bookings.sumConfirmedQuantity(eventId) > 0 || bookings.sumReservedQuantity(eventId, clock.instant()) > 0) {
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
        Hall hall = event.getHall();
        var currentPrices = event.getPricing().stream()
                .collect(Collectors.toMap(p -> p.getSection().getId(), p -> p));

        if (hall.getSections().isEmpty()) {
            throw new BusinessRuleException(
                    "Hall '" + hall.getName() + "' has no sections. Add a section before setting prices.");
        }

        Map<Long, Section> byId = hall.getSections().stream().filter(Section::sellable)
                .collect(Collectors.toMap(Section::getId, Function.identity()));
        Set<Long> seen = new HashSet<>();
        for (PricingItem item : request.prices()) {
            Section section = byId.get(item.sectionId());
            if (section == null) {
                throw new BusinessRuleException(
                        "Section %d does not belong to hall '%s'.".formatted(item.sectionId(), hall.getName()));
            }
            if (!seen.add(item.sectionId())) {
                throw new BusinessRuleException("Duplicate price for section '" + section.getName() + "'.");
            }
            EventPricing previous = currentPrices.get(item.sectionId());
            if (previous == null) event.addPricing(new EventPricing(section, item.price()));
            else previous.setPrice(item.price());
        }
        event.getPricing().removeIf(p -> !seen.contains(p.getSection().getId()));
        if (event.getStatus() == EventStatus.PUBLISHED) requirePricingComplete(event);
        return toResponse(event);
    }

    @Transactional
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
            requirePricingComplete(event);
            requireTablesWithinLimit(event);
        }
        event.setStatus(target);
        if (target == EventStatus.CANCELLED) reservations.releaseCancelledEventHolds(event);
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

    private void requirePricingComplete(Event event) {
        Hall hall = event.getHall();

        if (hall.getSections().stream().noneMatch(Section::sellable)) {
            throw new BusinessRuleException("Cannot publish: the hall has no sections.");
        }
        if (hall.isSeated() && hall.getSeats().stream().anyMatch(seat -> seat.getSection() == null)) {
            throw new BusinessRuleException(
                    "Cannot publish: every seat must belong to a seated section.");
        }

        Set<Long> pricedSections = event.getPricing().stream()
                .map(p -> p.getSection().getId())
                .collect(Collectors.toSet());
        for (Section section : hall.getSections()) {
            // Prices live only on the event: there is no hall-level fallback to inherit.
            if (section.sellable() && !pricedSections.contains(section.getId())) {
                throw new BusinessRuleException(
                        "Cannot publish: missing price for section '" + section.getName() + "'.");
            }
        }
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
        if (bookings.sumConfirmedQuantity(id) > 0 || bookings.sumReservedQuantity(id, clock.instant()) > 0) {
            return "This layout has confirmed bookings or active holds. Keep the current hall and layout.";
        }
        // Imported-ticket mode can outlive the stock. Keep the mode when the draft moves.
        if (inventory.hasLinkedTickets(id)) {
            return "Tickets are assigned or issued for this layout. Keep it or create a new event for a different layout.";
        }
        return null;
    }

    private void requireTablesWithinLimit(Event event) {
        if (new TablePlan(event).whole().stream().anyMatch(t -> t.guestCapacity() > policy.limitFor(event))) {
            throw new BusinessRuleException("A whole table exceeds this event's guest limit. Raise the limit or change the table.");
        }
    }

    private EventResponse toResponse(Event event) {
        var now = clock.instant();
        boolean open = event.openForBookingAt(now);
        // Whole tables own their chairs. Read one common projection for pricing and the map.
        EventSeatMapResponse map = (event.getStatus() == EventStatus.PUBLISHED || event.getStatus() == EventStatus.SOLD_OUT)
                && !new TablePlan(event).whole().isEmpty()
                ? reservations.getSeatMapAt(event.getId(), now) : null;
        Map<Long, Long> free = map != null
                ? map.sections().stream().collect(Collectors.toMap(SectionAvailabilityResponse::id, SectionAvailabilityResponse::available))
                : open ? seats.countAvailable(event.getId(), event.getHall().getId(), now, event.isExternalSeatTickets()).stream()
                    .collect(Collectors.toMap(SeatRepository.SectionCount::getSectionId,
                            SeatRepository.SectionCount::getAvailable))
                : Map.of();
        List<PricingResponse> pricing = event.getPricing().stream().map(price -> {
            Section section = price.getSection();
            long available = open ? free.getOrDefault(section.getId(), 0L) : 0L;
            if (open && map == null && section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION) {
                available = Math.max(0, (section.getCapacity() == null ? 0 : section.getCapacity())
                        - bookings.sumConfirmedQuantityBySection(event.getId(), section.getId())
                        - bookings.sumReservedQuantityBySection(event.getId(), section.getId(), now));
            }
            return PricingResponse.from(price, available);
        }).toList();
        var layoutEdit = event.getStatus() == EventStatus.DRAFT
                ? new EventResponse.LayoutEdit(layoutChangeBlock(event), event.isExternalSeatTickets(),
                        event.getTableOverrides().size()) : null;
        return EventResponse.from(event, pricing, policy.limitFor(event), map == null ? List.of() : map.tables(), layoutEdit);
    }
}
