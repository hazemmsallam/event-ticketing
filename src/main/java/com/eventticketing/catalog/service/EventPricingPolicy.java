package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventPricing;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.dto.PricingItem;
import com.eventticketing.catalog.dto.SetEventPricingRequest;
import com.eventticketing.common.exception.BusinessRuleException;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Event-owned prices. Drafts may be incomplete, publication must have one price per sellable section. */
final class EventPricingPolicy {
    private EventPricingPolicy() {}

    static void replace(Event event, SetEventPricingRequest request) {
        HallLayout hall = event.getLayout();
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
    }

    static void requirePricingComplete(Event event) {
        HallLayout hall = event.getLayout();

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
}
