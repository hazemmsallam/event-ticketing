package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.Hall;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.common.exception.BusinessRuleException;

import java.awt.geom.Area;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Validate the final physical plan under the hall lock, after resolving sales sections. */
final class HallStands {
    private HallStands() {}

    static void validate(Hall hall) {
        Map<String, StandItem> stands = new HashMap<>();
        Map<String, Area> footprints = new HashMap<>();
        for (var stand : hall.getStands()) {
            if (stand == null || stand.key() == null || !stand.key().matches("[A-Za-z0-9:_-]{1,64}")
                    || stands.putIfAbsent(stand.key(), stand) != null) {
                throw new BusinessRuleException("Each stand needs a distinct key in this layout.");
            }
            if (stand.name() == null || stand.name().isBlank() || stand.points() == null
                    || stand.tiering() == null || !"TIERED".equals(stand.tiering().mode())) {
                throw new BusinessRuleException("Provide a name, boundary and tier settings for each stand.");
            }
            TieredSeating.validate(SectionBookingMode.SEATED, stand.tiering());
            StageOutline.validateRing(stand.points(), hall.getLayoutWidth(), hall.getLayoutHeight(), "The stand", 2000);
            Area footprint = SectionGeometry.sectionArea(stand.points());
            for (var previous : footprints.values()) checkOverlap(footprint, previous);
            for (var section : hall.getSections()) {
                if (!section.getPoints().isEmpty()) checkOverlap(footprint, SectionGeometry.sectionArea(section.getPoints()));
            }
            footprints.put(stand.key(), footprint);
        }

        Set<Section> zones = new HashSet<>();
        Set<String> populated = new HashSet<>();
        for (var seat : hall.getSeats()) {
            if (seat.getStandKey() == null) continue;
            StandItem stand = stands.get(seat.getStandKey());
            if (stand == null) throw new BusinessRuleException("Unknown stand for seat " + seat.getLabel() + ".");
            var section = seat.getSection();
            if (seat.getTableKey() != null || section == null || section.getBookingMode() != SectionBookingMode.SEATED
                    || !section.getPoints().isEmpty()
                    || section.getTiering() != null && !"FLAT".equals(section.getTiering().mode())) {
                throw new BusinessRuleException("Seat " + seat.getLabel()
                        + " needs a seated sales section without its own outline, table or tiers.");
            }
            zones.add(section);
            populated.add(stand.key());
            if (!SectionGeometry.containsSeat(stand.points(), seat.getLayoutX(), seat.getLayoutY(),
                    seat.getLayoutWidth(), seat.getLayoutHeight(), seat.getRotationDegrees())) {
                throw new BusinessRuleException("Seat " + seat.getLabel() + " is outside stand " + stand.name() + ".");
            }
        }
        if (populated.size() != stands.size()) {
            throw new BusinessRuleException("Keep at least one seat on each stand or remove the empty stand.");
        }
        if (!zones.isEmpty() && hall.getSeats().stream()
                .anyMatch(s -> s.getStandKey() == null && zones.contains(s.getSection()))) {
            throw new BusinessRuleException("A stand sales section cannot contain floor seats.");
        }
    }

    private static void checkOverlap(Area first, Area second) {
        if (!first.getBounds2D().intersects(second.getBounds2D())) return;
        Area overlap = (Area) first.clone();
        overlap.intersect(second);
        if (!overlap.isEmpty()) throw new BusinessRuleException("A stand overlaps another stand or floor section.");
    }

    // New sales zones require prices before they can go on sale, even if no seat ID changed.
    static void checkLivePrices(Hall hall, List<Event> events) {
        if (hall.getStands().isEmpty()) return;
        for (Event event : events) {
            if (event.getStatus() != EventStatus.PUBLISHED && event.getStatus() != EventStatus.SOLD_OUT) continue;
            var priced = event.getPricing().stream().map(p -> p.getSection().getId()).collect(Collectors.toSet());
            for (var seat : hall.getSeats()) {
                if (seat.getStandKey() != null && !priced.contains(seat.getSection().getId())) {
                    throw new BusinessRuleException("Stand section '" + seat.getSection().getName()
                            + "' has no price for '" + event.getName() + "'. Use a draft layout or an existing priced section.");
                }
            }
        }
    }
}
