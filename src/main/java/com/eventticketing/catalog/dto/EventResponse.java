package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Full event detail including hall summary, organizer and pricing.
 */
public record EventResponse(
        Long id,
        String name,
        String description,
        String category,
        String imageUrl,
        String tagline,
        boolean featured,
        Set<String> tags,
        Instant startAt,
        Instant endAt,
        EventStatus status,
        int maxCapacity,
        int maxTicketsPerBooking,
        boolean seatMap3d,
        boolean allowViewSwitch,
        OrganizerResponse organizer,
        HallSummaryResponse hall,
        List<PricingResponse> pricing,
        List<com.eventticketing.reservation.dto.TableAvailability> tables,
        Long layoutId,
        String layoutName,
        @JsonInclude(JsonInclude.Include.NON_NULL) LayoutEdit layoutEdit
) implements VenuePresentation {
    public record LayoutEdit(String blockReason, boolean importedTickets, int tableOverrides) {}

    public static EventResponse from(Event e, List<PricingResponse> pricing, int limit) {
        return from(e, pricing, limit, List.of(), null);
    }

    public static EventResponse from(Event e, List<PricingResponse> pricing, int limit,
                                     List<com.eventticketing.reservation.dto.TableAvailability> tables,
                                     LayoutEdit layoutEdit) {
        return new EventResponse(
                e.getId(),
                e.getName(),
                e.getDescription(),
                e.getCategory(),
                e.getImageUrl(),
                e.getTagline(),
                e.isFeatured(),
                e.getTags() == null ? new LinkedHashSet<>() : new LinkedHashSet<>(e.getTags()),
                e.getStartAt(),
                e.getEndAt(),
                e.getStatus(),
                e.getLayout().getCapacity(),
                limit,
                e.isSeatMap3d(),
                e.isAllowViewSwitch(),
                OrganizerResponse.from(e.getOrganizer()),
                HallSummaryResponse.from(e.getLayout()),
                pricing, tables, e.getLayout().getId(), e.getLayout().getLayoutName(), layoutEdit
        );
    }
}
