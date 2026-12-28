package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.dto.HallDesign;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SeatMapObject;
import com.eventticketing.common.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoomBoundsTest {
    private final List<PointItem> outline = List.of(new PointItem(0, 0), new PointItem(300, 0),
            new PointItem(300, 150), new PointItem(100, 150), new PointItem(100, 300), new PointItem(0, 300));

    private HallLayout room() {
        HallLayout hall = new HallLayout();
        var scene = new HallDesign.Scene("classic", 7, outline, List.of(), Map.of(), Map.of());
        hall.setHallDesign(new HallDesign(2, 1, null, List.of(), null, scene));
        return hall;
    }

    @Test void wallsCheckWholeEdgesEvenWhenCornersAreInside() {
        var triangle = List.of(new PointItem(10, 10), new PointItem(290, 120), new PointItem(90, 290));
        assertThatThrownBy(() -> RoomBounds.check(SectionGeometry.sectionArea(outline),
                SectionGeometry.sectionArea(triangle), "Floor")).isInstanceOf(BusinessRuleException.class);
    }

    @Test void changingStageOrWallsChecksExistingSeatFootprints() {
        var hall = room();
        var seat = new Seat();
        seat.setId(1L);
        seat.setLabel("A1");
        seat.setLayoutX(90);
        seat.setLayoutY(200);
        seat.setLayoutWidth(10);
        seat.setLayoutHeight(10);
        seat.setRotationDegrees(0);
        hall.getSeats().add(seat);
        RoomBounds.validate(hall);
        seat.setRotationDegrees(45);
        assertThatThrownBy(() -> RoomBounds.validate(hall)).hasMessageContaining("A1");
        seat.setRotationDegrees(0);
        hall.setStagePoints(List.of(new PointItem(50, 180), new PointItem(99, 180), new PointItem(99, 270)));
        assertThatThrownBy(() -> RoomBounds.validate(hall)).hasMessageContaining("A1");
    }

    @Test void originalTreadFrameIsAvailableIn3dOnly() {
        var hall = room();
        hall.setArchitectureTemplate("CUSTOM_HALL");
        var frame = new HallDesign.TreadFrame(120, -220, 250.5, 22.8, .007);
        var scene = new HallDesign.Scene("classic", 7, outline, List.of(), Map.of(), Map.of(),
                Map.of("hall-rear-2", frame));
        hall.setHallDesign(new HallDesign(2, 1, null, List.of(), null, scene));
        var three = (SeatMapObject.SeatingTiers) SeatMapObject.forHall(hall, true).getFirst();
        var two = (SeatMapObject.SeatingTiers) SeatMapObject.forHall(hall, false).getFirst();
        assertThat(three.viewerData().hallScene().treadFrames()).containsEntry("hall-rear-2", frame);
        assertThat(two.viewerData().hallScene().treadFrames()).isNull();
    }

    @Test void twoDimensionalMapReceivesWallsWithoutMaterials() {
        var object = (SeatMapObject.SeatingTiers) SeatMapObject.forHall(room(), false).getFirst();
        assertThat(object.viewerData().hallScene().outline()).isEqualTo(outline);
        assertThat(object.viewerData().hallScene().textures()).isNull();
        assertThat(object.viewerData().stands()).isEmpty();
    }
}
