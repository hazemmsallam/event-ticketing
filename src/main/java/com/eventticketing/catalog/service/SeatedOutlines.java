package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionShape;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.common.exception.BusinessRuleException;

import java.awt.geom.Area;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Fill in missing boundaries without changing a single seat's sales assignment. */
final class SeatedOutlines {
    private SeatedOutlines() {}

    static void complete(HallLayout hall, StandItem stand, Set<Section> sections, List<Seat> seats) {
        for (var section : sections) {
            if (section.surfaceKey() == null && !section.getPoints().isEmpty()) {
                throw new BusinessRuleException("One section boundary cannot span multiple stands.");
            }
        }
        if (sections.stream().noneMatch(s -> s.getPoints().isEmpty())) return;
        // A single polygon cannot describe a shared section on disconnected stands.
        if (sections.stream().anyMatch(s -> s.surfaceKey() == null)) return;
        if (sections.size() == 1) {
            setOutline(sections.iterator().next(), stand.points());
            return;
        }

        // Older editors can split prices by chair without supplying any polygons.
        // Use tight convex boundaries only when every part fits without overlap.
        var bySection = seats.stream().collect(Collectors.groupingBy(Seat::getSection));
        var proposed = new HashMap<Section, List<PointItem>>();
        var occupied = new ArrayList<Area>();
        var surface = SectionGeometry.sectionArea(stand.points());
        for (var section : sections) {
            List<PointItem> ring = section.getPoints();
            if (ring.isEmpty()) {
                ring = hull(bySection.getOrDefault(section, List.of()));
                if (ring.size() < 3 || ring.size() > 2000 || ring.stream().anyMatch(p -> p.x() < 0 || p.y() < 0
                        || p.x() > hall.getLayoutWidth() || p.y() > hall.getLayoutHeight())) return;
                proposed.put(section, ring);
            } else {
                StageOutline.validateRing(ring, hall.getLayoutWidth(), hall.getLayoutHeight(),
                        "Seated section '" + section.getName() + "'", 2000);
            }
            Area zone = SectionGeometry.sectionArea(ring);
            var outside = (Area) zone.clone();
            outside.subtract(surface);
            if (!outside.isEmpty()) return;
            for (var other : occupied) {
                if (!zone.getBounds2D().intersects(other.getBounds2D())) continue;
                var overlap = (Area) zone.clone();
                overlap.intersect(other);
                if (!overlap.isEmpty()) return;
            }
            occupied.add(zone);
        }
        proposed.forEach(SeatedOutlines::setOutline);
    }

    private static void setOutline(Section section, List<PointItem> points) {
        section.setShapeKind(SectionShape.POLYGON);
        section.setPoints(new ArrayList<>(points));
    }

    // Monotone chain over the corners of the actual rotated chair footprints.
    private static List<PointItem> hull(List<Seat> seats) {
        var corners = new ArrayList<PointItem>();
        double[] xy = new double[6];
        for (Seat seat : seats) {
            var path = SectionGeometry.footprint(seat).getPathIterator(null);
            for (; !path.isDone(); path.next()) {
                if (path.currentSegment(xy) != PathIterator.SEG_CLOSE) corners.add(new PointItem(xy[0], xy[1]));
            }
        }
        if (corners.isEmpty()) return List.of();
        corners.sort(Comparator.comparingDouble(PointItem::x).thenComparingDouble(PointItem::y));
        var outline = chain(corners);
        outline.addAll(chain(corners.reversed()));
        return outline;
    }

    private static ArrayList<PointItem> chain(List<PointItem> points) {
        var chain = new ArrayList<PointItem>();
        for (PointItem c : points) {
            while (chain.size() >= 2) {
                var a = chain.get(chain.size() - 2);
                var b = chain.getLast();
                if ((b.x() - a.x()) * (c.y() - a.y()) > (b.y() - a.y()) * (c.x() - a.x())) break;
                chain.removeLast();
            }
            chain.add(c);
        }
        chain.removeLast();
        return chain;
    }
}
