package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SurfaceType;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.common.exception.BusinessRuleException;

import java.awt.BasicStroke;
import java.awt.geom.Area;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Validate the final physical plan under the hall lock, after resolving sales sections. */
final class HallStands {
    private HallStands() {}

    static boolean raised(SectionTiering tiering) {
        return TieredSeating.isTerrace(tiering) || tiering != null && "TIERED".equals(tiering.mode());
    }

    /**
     * The section tool and legacy templates submit one physical outline per raised section.
     * Move it to a surface only when the whole section belongs there. Keep table layouts
     * and unbounded drafts on the floor, and leave explicit surface assignments alone.
     */
    static void promoteLegacy(HallLayout hall) {
        var candidates = hall.getSections().stream()
                .filter(s -> s.surfaceKey() == null && raised(s.getTiering()))
                .filter(s -> s.getPoints().size() >= 3 && s.getPoints().size() <= 2000).toList();
        if (candidates.isEmpty()) return;
        var bySection = hall.getSeats().stream().filter(s -> s.getSection() != null)
                .collect(Collectors.groupingBy(Seat::getSection));
        var stands = new ArrayList<>(hall.getStands());
        Map<Section, String> promoted = new HashMap<>();
        for (var section : candidates) {
            var points = section.getPoints();
            var seats = bySection.getOrDefault(section, List.of());
            if (hall.getTables().stream().anyMatch(t -> t.getSection() == section
                    || SectionGeometry.contains(points, t.getLayoutX() + t.getLayoutWidth() / 2d,
                            t.getLayoutY() + t.getLayoutDepth() / 2d))) continue;
            if (seats.stream().anyMatch(s -> s.getStandKey() != null || s.getTable() != null
                    || !SectionGeometry.containsSeat(points, s.getLayoutX(), s.getLayoutY(),
                            s.getLayoutWidth(), s.getLayoutHeight(), s.getRotationDegrees()))) continue;
            var t = section.getTiering();
            boolean ga = TieredSeating.isTerrace(t);
            int steps = ga ? t.heights().size() : levels(t, seats);
            if (steps == 0) continue;
            if (stands.size() >= 500) throw new BusinessRuleException("Use at most 500 stands in one layout.");
            var type = "OUTDOOR".equals(t.setting()) && points.size() >= 26
                    ? SurfaceType.CURVED_TIERED : SurfaceType.TIERED;
            String key = "stand-" + UUID.randomUUID();
            var profile = ga ? new SectionTiering("TIERED", t.setting(), t.angle(), t.rise(), t.base(), t.heights()) : t;
            stands.add(new StandItem(key, section.getName(), new ArrayList<>(points), profile, type, steps));
            promoted.put(section, key);
        }
        if (promoted.isEmpty()) return;
        hall.setStands(stands);
        promoted.forEach((section, key) -> {
            var surface = hall.surface(key);
            section.setSurface(surface);
            section.setTiering(null);
        });
    }

    // Match viewer/v1/seating-tiers.js: separately labelled blocks at the same depth
    // share a tread. A complete template profile can also include vacant levels.
    private static int levels(SectionTiering t, List<Seat> seats) {
        double radians = Math.toRadians(t.angle());
        double c = Math.cos(radians), s = Math.sin(radians);
        var rows = seats.stream().collect(Collectors.groupingBy(Seat::getRowLabel,
                Collectors.averagingDouble(seat -> c * (seat.getLayoutY() + seat.getLayoutHeight() / 2d)
                        - s * (seat.getLayoutX() + seat.getLayoutWidth() / 2d))));
        int count = 0;
        double previous = Double.NEGATIVE_INFINITY;
        for (double depth : rows.values().stream().sorted().toList()) {
            if (depth - previous <= 1) continue;
            previous = depth;
            count++;
        }
        if (t.heights() == null || t.heights().size() <= count || t.heights().size() > 30) return count;
        int last = -1;
        for (int i = 1; i <= t.heights().size(); i++) {
            Integer height = t.heights().get(Integer.toString(i));
            if (height == null || height <= last) return count;
            last = height;
        }
        return t.heights().size();
    }

    static void validate(HallLayout hall) {
        Map<String, StandItem> stands = new HashMap<>();
        Map<String, Area> footprints = new HashMap<>();
        for (var stand : hall.getStands()) {
            if (stand == null || stand.key() == null || !stand.key().matches("[A-Za-z0-9:_-]{1,64}")
                    || stands.putIfAbsent(stand.key(), stand) != null) {
                throw new BusinessRuleException("Each stand needs a distinct key in this layout.");
            }
            boolean flat = stand.type() == SurfaceType.FLAT;
            if (stand.name() == null || stand.name().isBlank() || stand.points() == null
                    || stand.tiering() == null || !(flat ? "FLAT" : "TIERED").equals(stand.tiering().mode())) {
                throw new BusinessRuleException("Provide a name, boundary and tier settings for each stand.");
            }
            if (stand.steps() != null && (flat ? stand.steps() != 0 : stand.steps() < 1 || stand.steps() > 5000)) {
                throw new BusinessRuleException("Use zero steps on a flat surface or 1–5000 steps on a stand.");
            }
            TieredSeating.validate(SectionBookingMode.SEATED, stand.tiering());
            StageOutline.validateRing(stand.points(), hall.getLayoutWidth(), hall.getLayoutHeight(), "The stand", 2000);
            Area footprint = SectionGeometry.sectionArea(stand.points());
            for (var previous : footprints.values()) checkOverlap(footprint, previous);
            footprints.put(stand.key(), footprint);
        }

        Map<String, List<Section>> admission = new HashMap<>();
        Map<String, Set<Section>> seated = new HashMap<>();
        Map<String, List<Seat>> chairs = new HashMap<>();
        for (var section : hall.getSections()) {
            String key = section.surfaceKey();
            if (section.getSurface() == null) {
                throw new BusinessRuleException("Choose one surface for section " + section.getName() + ".");
            }
            if (!section.sellable() && (key == null || section.getPoints().size() < 3)) {
                throw new BusinessRuleException("An empty section requires a surface and a boundary.");
            }
            if (key != null) {
                var surface = stands.get(key);
                if (surface == null) throw new BusinessRuleException("A section still references a removed surface.");
                if (section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION) {
                    admission.computeIfAbsent(key, ignored -> new ArrayList<>()).add(section);
                    continue;
                }
                // A legacy client can retry a promoted section. Only the stand owns the rise.
                if (surface.points().equals(section.getPoints()) && surface.tiering().equals(section.getTiering())) {
                    section.setTiering(null);
                }
                if (section.getTiering() != null && !"FLAT".equals(section.getTiering().mode())) {
                    throw new BusinessRuleException("A seated surface section inherits its steps from the surface.");
                }
                seated.computeIfAbsent(key, ignored -> new HashSet<>()).add(section);
                continue;
            }
            if (!section.getPoints().isEmpty()) {
                Area area = SectionGeometry.sectionArea(section.getPoints());
                for (var footprint : footprints.values()) checkOverlap(footprint, area);
            }
        }
        for (var seat : hall.getSeats()) {
            if (seat.getSection() == null) throw new BusinessRuleException("Choose a section for seat " + seat.getLabel() + ".");
            if (seat.getStandKey() == null) continue;
            StandItem stand = stands.get(seat.getStandKey());
            if (stand == null) throw new BusinessRuleException("Unknown stand for seat " + seat.getLabel() + ".");
            var section = seat.getSection();
            if (section != null && section.surfaceKey() != null
                    && !section.surfaceKey().equals(stand.key())) {
                throw new BusinessRuleException("Seat " + seat.getLabel() + " is on the wrong stand for its section.");
            }
            if ((seat.getTable() != null && stand.type() != SurfaceType.FLAT) || section == null || section.getBookingMode() != SectionBookingMode.SEATED
                    || section.getTiering() != null && !"FLAT".equals(section.getTiering().mode())) {
                throw new BusinessRuleException("Seat " + seat.getLabel()
                        + " needs a seated sales section. Tables require a flat surface.");
            }
            seated.computeIfAbsent(stand.key(), ignored -> new HashSet<>()).add(section);
            chairs.computeIfAbsent(stand.key(), ignored -> new ArrayList<>()).add(seat);
            if (!SectionGeometry.containsSeat(stand.points(), seat.getLayoutX(), seat.getLayoutY(),
                    seat.getLayoutWidth(), seat.getLayoutHeight(), seat.getRotationDegrees())) {
                throw new BusinessRuleException("Seat " + seat.getLabel() + " is outside stand " + stand.name() + ".");
            }
        }
        for (var stand : stands.values()) {
            String key = stand.key();
            if (!chairs.containsKey(key) && !admission.containsKey(key)) stand.admissionTiering();
            var sections = seated.getOrDefault(key, Set.of());
            var members = chairs.getOrDefault(key, List.of());
            var ga = admission.getOrDefault(key, List.of());
            if (!ga.isEmpty()) stand.admissionTiering();
            if (sections.isEmpty() && ga.size() == 1 && ga.getFirst().getPoints().isEmpty()) {
                ga.getFirst().setPoints(new ArrayList<>(stand.points()));
            }
            var all = new ArrayList<>(sections);
            all.addAll(ga);
            if (all.size() > 1 && all.stream().anyMatch(s -> s.getBookingMode() != SectionBookingMode.SEATED)
                    && all.stream().anyMatch(s -> s.getPoints().isEmpty())) {
                throw new BusinessRuleException("Draw a separate boundary for each section on a mixed surface.");
            }
            if (!sections.isEmpty()) SeatedOutlines.complete(hall, stand, sections, members);
            validateZones(hall, stand, footprints.get(key), all, members);
        }
        hall.getSections().stream().filter(s -> s.surfaceKey() != null)
                .forEach(s -> s.setTiering(null));
    }

    private static void validateZones(HallLayout hall, StandItem stand, Area footprint,
                                      Iterable<Section> sections, List<Seat> seats) {
        // A split can leave aisles uncovered. Compare polygons, not just their corners,
        // so an edge crossing a concave cut-out cannot escape the physical surface.
        Map<Section, Area> zones = new HashMap<>();
        for (var section : sections) {
            boolean seated = section.getBookingMode() == SectionBookingMode.SEATED;
            if (seated && section.getPoints().isEmpty()) continue;
            String subject = (seated ? "Seated" : "Admission") + " section '" + section.getName() + "'";
            StageOutline.validateRing(section.getPoints(), hall.getLayoutWidth(), hall.getLayoutHeight(), subject, 2000);
            Area zone = SectionGeometry.sectionArea(section.getPoints());
            if (extendsBeyondSurface(zone, footprint)) {
                throw new BusinessRuleException(subject + " must be inside surface '" + stand.name() + "'.");
            }
            for (var other : zones.entrySet()) {
                if (!other.getValue().getBounds2D().intersects(zone.getBounds2D())) continue;
                Area overlap = (Area) zone.clone();
                overlap.intersect(other.getValue());
                if (hasInteriorBeyondEdge(overlap, other.getValue())) {
                    throw new BusinessRuleException(subject + " overlaps '" + other.getKey().getName() + "'.");
                }
            }
            zones.put(section, zone);
        }
        for (var seat : seats) {
            var owner = seat.getSection();
            if (zones.containsKey(owner)) {
                if (owner.getPoints().equals(stand.points())) continue; // already checked against the stand
                var outside = SectionGeometry.footprint(seat);
                outside.subtract(zones.get(owner));
                if (hasInteriorBeyondEdge(outside, zones.get(owner))) {
                    throw new BusinessRuleException("Seat " + seat.getLabel() + " is outside section " + owner.getName() + ".");
                }
            } else if (!zones.isEmpty()) {
                // An unbounded/shared fare must not occupy a neighbour's drawn zone.
                var chair = SectionGeometry.footprint(seat);
                for (var other : zones.entrySet()) {
                    if (!other.getValue().getBounds2D().intersects(chair.getBounds2D())) continue;
                    var intersection = (Area) chair.clone();
                    intersection.intersect(other.getValue());
                    if (hasInteriorBeyondEdge(intersection, other.getValue())) {
                        throw new BusinessRuleException("Seat " + seat.getLabel() + " overlaps section "
                                + other.getKey().getName() + ".");
                    }
                }
            }
        }
    }

    // Two coincident sloping edges may produce a zero-width remnant in Area.
    // Apply the tolerance before the subtraction, while the actual ring is intact.
    static boolean extendsBeyondSurface(Area zone, Area footprint) {
        var outside = (Area) zone.clone();
        outside.subtract(footprint);
        if (outside.isEmpty()) return false;
        var expanded = (Area) footprint.clone();
        var edge = new BasicStroke(.002f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        expanded.add(new Area(edge.createStrokedShape(footprint)));
        outside = (Area) zone.clone();
        outside.subtract(expanded);
        return !outside.isEmpty();
    }

    // A divider clipped to a rotated edge can differ by floating-point roundoff.
    // Ignore only the strip within 0.00001 layout pixels of that boundary.
    private static boolean hasInteriorBeyondEdge(Area remainder, Area boundary) {
        if (remainder.isEmpty()) return false;
        var edge = new BasicStroke(0.00002f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        remainder.subtract(new Area(edge.createStrokedShape(boundary)));
        return !remainder.isEmpty();
    }

    private static void checkOverlap(Area first, Area second) {
        if (!first.getBounds2D().intersects(second.getBounds2D())) return;
        Area overlap = (Area) first.clone();
        overlap.intersect(second);
        if (!overlap.isEmpty()) throw new BusinessRuleException("A stand overlaps another stand or floor section.");
    }

    // New sales zones require prices before they can go on sale, even if no seat ID changed.
    static void checkLivePrices(HallLayout hall, List<Event> events, boolean includeFloor) {
        if (!includeFloor && hall.getStands().isEmpty()) return;
        for (Event event : events) {
            if (event.getStatus() != EventStatus.PUBLISHED && event.getStatus() != EventStatus.SOLD_OUT) continue;
            var priced = event.getPricing().stream().map(p -> p.getSection().getId()).collect(Collectors.toSet());
            for (var section : hall.getSections()) {
                if (section.sellable() && (includeFloor || section.surfaceKey() != null || section.getSurface() == null) && !priced.contains(section.getId())) {
                    throw new BusinessRuleException("Stand section '" + section.getName()
                            + "' has no price for '" + event.getName() + "'. Use a draft layout or an existing priced section.");
                }
            }
        }
    }
}
