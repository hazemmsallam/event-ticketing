package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.LayoutSurface;
import com.eventticketing.catalog.domain.SurfaceType;

import java.util.*;

/** Physical plan, including the canvas floor. A shared fare can appear on more than one surface. */
public record SurfaceResponse(Long id, String key, String name, SurfaceType type, boolean floor, Integer steps,
                              List<PointItem> points, SectionTiering tiering, List<Long> sectionIds) {
    public static List<SurfaceResponse> forLayout(HallLayout hall) {
        Map<String, SortedSet<Long>> groups = new HashMap<>();
        for (var section : hall.getSections()) {
            if (section.getSurface() != null) {
                groups.computeIfAbsent(section.getSurface().getKey(), k -> new TreeSet<>()).add(section.getId());
            }
        }
        for (var seat : hall.getSeats()) {
            if (seat.getStandKey() != null && seat.getSection() != null) {
                groups.computeIfAbsent(seat.getStandKey(), k -> new TreeSet<>()).add(seat.getSection().getId());
            }
        }
        return hall.getSurfaces().stream().map(s -> new SurfaceResponse(s.getId(), s.getKey(), s.getName(),
                s.getType(), LayoutSurface.FLOOR.equals(s.getKey()), s.getSteps(), s.getPoints(), s.getTiering(),
                List.copyOf(groups.getOrDefault(s.getKey(), Collections.emptySortedSet())))).toList();
    }
}
