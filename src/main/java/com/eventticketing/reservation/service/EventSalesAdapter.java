package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.PricingResponse;
import com.eventticketing.catalog.repository.SeatRepository;
import com.eventticketing.catalog.service.EventSales;
import com.eventticketing.catalog.service.LayoutSales;
import com.eventticketing.catalog.service.TablePlan;
import com.eventticketing.reservation.dto.EventSeatMapResponse;
import com.eventticketing.reservation.dto.SectionAvailabilityResponse;
import com.eventticketing.reservation.repository.BookingRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Adapter for pricing and publication. The catalog never opens a reservation transaction itself. */
@Service
@lombok.RequiredArgsConstructor
final class EventSalesAdapter implements EventSales {
    private final SeatRepository seats;
    private final BookingRepository bookings;
    private final ReservationService reservations;
    private final TicketInventoryService inventory;
    private final LayoutSales layoutSales;

    @Override
    public boolean hasOrders(Long id, Instant now) {
        return layoutSales.hasOrders(id, now);
    }

    @Override
    public boolean hasLinkedTickets(Long id) {
        return inventory.hasLinkedTickets(id);
    }

    @Override
    public void capHolds(Long id, Instant cutoff, Instant now) {
        bookings.capPendingHolds(id, cutoff, now);
    }

    @Override
    public void releaseCancelledEventHolds(Event event) {
        reservations.releaseCancelledEventHolds(event);
    }

    @Override
    public int limitFor(Event event) {
        return layoutSales.limitFor(event);
    }

    @Override
    public Snapshot snapshot(Event event, Instant now) {
        boolean open = event.openForBookingAt(now);
        // Whole tables own their chairs. Read one common projection for pricing and the map.
        EventSeatMapResponse map = (event.getStatus() == EventStatus.PUBLISHED || event.getStatus() == EventStatus.SOLD_OUT)
                && !new TablePlan(event).whole().isEmpty()
                ? reservations.getPriceSummaryAt(event.getId(), now) : null;
        Map<Long, Long> free = map != null
                ? map.sections().stream().collect(Collectors.toMap(SectionAvailabilityResponse::id, SectionAvailabilityResponse::available))
                : open ? seats.countAvailable(event.getId(), event.getLayout().getId(), now, event.isExternalSeatTickets()).stream()
                    .collect(Collectors.toMap(SeatRepository.SectionCount::getSectionId,
                            SeatRepository.SectionCount::getAvailable))
                : Map.of();
        List<PricingResponse> pricing = event.getPricing().stream().map(price -> {
            Section section = price.getSection();
            long available = open ? free.getOrDefault(section.getId(), 0L) : 0L;
            if (open && map == null && section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION) {
                available = Math.max(0, (section.getCapacity() == null ? 0 : section.getCapacity())
                        - layoutSales.occupied(event.getId(), section.getId(), now));
            }
            return PricingResponse.from(price, available);
        }).toList();
        return new Snapshot(pricing, map == null ? List.of() : map.tables());
    }
}
