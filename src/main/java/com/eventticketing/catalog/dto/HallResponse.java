package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.domain.SeatNumberingScheme;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record HallResponse(
        Long id,
        String name,
        String address,
        String googleMapsUrl,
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
        List<StandItem> stands,
        HallType hallType,
        String architectureTemplate, String rendererKey, Integer rendererVersion,
        @JsonInclude(JsonInclude.Include.NON_NULL) StadiumDesign stadiumDesign,
        @JsonInclude(JsonInclude.Include.NON_NULL) HallDesign hallDesign
) {
    public static HallResponse from(HallLayout hall) {
        // Resolve linked names and physical keys from the layout collections in bulk.
        org.hibernate.Hibernate.initialize(hall.getSurfaces());
        var sections = hall.getSections().stream().map(SectionResponse::from).toList();
        var elements = hall.getLayoutElements().stream().map(LayoutObjectResponse::from).toList();
        return from(hall, hall.getSeats().stream().map(SeatResponse::from).toList(), elements, sections);
    }

    public static HallResponse from(HallLayout h, List<SeatResponse> seats,
                                    List<LayoutObjectResponse> layoutObjects,
                                    List<SectionResponse> sections) {
        var venue = h.venue();
        return new HallResponse(h.getId(), venue.getName(), venue.getAddress(), venue.getGoogleMapsUrl(), h.getCapacity(),
                h.isSeated(), h.getNumberingScheme(),
                h.getLayoutWidth(), h.getLayoutHeight(), seats, layoutObjects, sections,
                h.getStagePoints(), h.getVenueStyle(), venue.getImageUrls(), venue.getId(), h.getLayoutName(),
                java.util.Objects.equals(h.getId(), venue.preferredLayoutId()), h.getStands(), venue.getHallType(), h.getArchitectureTemplate(), h.rendererKey(), h.rendererVersion(),
                h.getStadiumDesign(), h.getHallDesign() == null ? null : h.getHallDesign().architecture());
    }
}
