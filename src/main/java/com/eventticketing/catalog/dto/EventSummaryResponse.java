package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventPricing;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.service.TablePlan;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Lightweight event projection for list endpoints (e.g. the mobile "available events" list).
 * Carries just enough content for the Flutter card to render without a second round-trip.
 */
public record EventSummaryResponse(
        Long id,
        String name,
        String category,
        String imageUrl,
        String tagline,
        boolean featured,
        Set<String> tags,
        Instant startAt,
        Instant endAt,
        EventStatus status,
        Long hallId,
        String hallName,
        String hallAddress,
        String googleMapsUrl,
        boolean seated,
        BigDecimal startingPrice,
        boolean seatMap3d,
        boolean allowViewSwitch,
        Long layoutId,
        String layoutName
) implements VenuePresentation {
    public static EventSummaryResponse from(Event e) {
        var venue = e.getLayout().venue();
        return new EventSummaryResponse(
                e.getId(),
                e.getName(),
                e.getCategory(),
                e.getImageUrl(),
                e.getTagline(),
                e.isFeatured(),
                e.getTags() == null ? new LinkedHashSet<>() : new LinkedHashSet<>(e.getTags()),
                e.getStartAt(),
                e.getEndAt(),
                e.getStatus(),
                venue.getId(),
                venue.getName(),
                venue.getAddress(), venue.getGoogleMapsUrl(),
                e.getLayout().isSeated(),
                startingPrice(e),
                e.isSeatMap3d(),
                e.isAllowViewSwitch(),
                e.getLayout().getId(),
                e.getLayout().getLayoutName()
        );
    }

    private static BigDecimal startingPrice(Event event) {
        // Without overrides every table inherits its section price. Avoid loading the layout.
        if (event.getTableOverrides().isEmpty()) {
            return event.getPricing().stream().map(EventPricing::getPrice).min(BigDecimal::compareTo).orElse(null);
        }
        TablePlan plan = new TablePlan(event);
        var standalone = event.getLayout().getSeats().stream()
                .filter(s -> s.getSection() != null && plan.individual(s.getId()))
                .map(s -> s.getSection().getId()).collect(Collectors.toSet());
        var sections = event.getPricing().stream().filter(p ->
                        p.getSection().getBookingMode() == SectionBookingMode.GENERAL_ADMISSION
                                || standalone.contains(p.getSection().getId()))
                .map(EventPricing::getPrice);
        return Stream.concat(sections, plan.whole().stream().map(TableOffer::price))
                .filter(Objects::nonNull).min(BigDecimal::compareTo).orElse(null);
    }
}
