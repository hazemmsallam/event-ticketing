package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.TableShape;
import com.eventticketing.common.exception.BusinessRuleException;

import java.awt.BasicStroke;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;

/** Check the final geometry, including unchanged inventory when only the room changed. */
final class RoomBounds {
    private RoomBounds() {}

    static void validate(HallLayout hall) {
        if (hall.getHallDesign() == null) return;
        var room = SectionGeometry.sectionArea(hall.getHallDesign().scene().outline());
        // Allow subpixel roundoff along a shared wall, including reprojected curved edges.
        room.add(new Area(new BasicStroke(.002f).createStrokedShape(room)));
        for (var surface : hall.getStands()) {
            check(room, SectionGeometry.sectionArea(surface.points()), "Surface " + surface.name());
        }
        for (var section : hall.getSections()) {
            check(room, SectionGeometry.sectionArea(section.getPoints()), "Section " + section.getName());
        }
        if (hall.getStagePoints() != null) room.subtract(SectionGeometry.sectionArea(hall.getStagePoints()));
        for (var seat : hall.getSeats()) {
            check(room, SectionGeometry.footprint(seat), "Seat " + seat.getLabel());
        }
        for (var table : hall.getTables()) {
            var footprint = table.getShape() == TableShape.CIRCLE
                    ? new Area(new Ellipse2D.Double(table.getLayoutX(), table.getLayoutY(),
                            table.getLayoutWidth(), table.getLayoutDepth()))
                    : SectionGeometry.footprint(table.getLayoutX(), table.getLayoutY(),
                            table.getLayoutWidth(), table.getLayoutDepth(), table.getRotationDegrees());
            check(room, footprint, "Table " + table.getLabel());
        }
    }

    static void check(Area usable, Area footprint, String label) {
        if (usable.contains(footprint.getBounds2D())) return;
        footprint.subtract(usable);
        if (!footprint.isEmpty()) {
            throw new BusinessRuleException(label + " extends outside the room or overlaps the stage.");
        }
    }
}
