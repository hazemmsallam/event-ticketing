package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.Hall;
import com.eventticketing.catalog.domain.SeatNumberingScheme;

import java.util.List;

public record HallResponse(
        Long id,
        String name,
        String address,
        int capacity,
        boolean seated,
        SeatNumberingScheme numberingScheme,
        Integer layoutWidth,
        Integer layoutHeight,
        List<SeatResponse> seats,
        List<LayoutObjectResponse> layoutObjects,
        List<SectionResponse> sections,
        List<PointItem> stagePoints,
        String venueStyle,
        List<String> imageUrls,
        Long hallId,
        String layoutName,
        boolean defaultLayout,
        List<StandItem> stands
) {
    public static HallResponse from(Hall hall) {
        return from(hall, hall.getSeats().stream().map(SeatResponse::from).toList(),
                hall.getLayoutObjects().stream().map(LayoutObjectResponse::from).toList(),
                hall.getSections().stream().map(SectionResponse::from).toList());
    }

    public static HallResponse from(Hall h, List<SeatResponse> seats,
                                    List<LayoutObjectResponse> layoutObjects,
                                    List<SectionResponse> sections) {
        Hall venue = h.venue();
        return new HallResponse(h.getId(), venue.getName(), venue.getAddress(), h.getCapacity(),
                h.isSeated(), h.getNumberingScheme(),
                h.getLayoutWidth(), h.getLayoutHeight(), seats, layoutObjects, sections,
                h.getStagePoints(), h.getVenueStyle(), venue.getImageUrls(), venue.getId(), h.getLayoutName(),
                java.util.Objects.equals(h.getId(), h.preferredLayout().getId()), h.getStands());
    }
}
