package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SurfaceType;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Layout and presentation data sent to the mobile venue viewer. */
public sealed interface SeatMapObject permits LayoutObjectResponse, SeatMapObject.SeatingTiers {
    static List<SeatMapObject> forHall(HallLayout hall, boolean threeDimensional) {
        return forHall(hall, threeDimensional, hall.getAppearance());
    }

    static List<SeatMapObject> forHall(HallLayout hall, boolean threeDimensional, VenueAppearance appearance) {
        List<SeatMapObject> objects = new ArrayList<>();
        hall.getLayoutElements().forEach(item -> objects.add(LayoutObjectResponse.from(item)));
        if (threeDimensional) {
            Map<String, SectionTiering> settings = new LinkedHashMap<>();
            for (var section : hall.getSections()) {
                var tiering = section.presentationTiering();
                if (tiering == null || "AUTO".equals(tiering.mode())) continue;
                if (section.getBookingMode() == SectionBookingMode.SEATED
                        || "TERRACE".equals(tiering.mode())) {
                    settings.put("section:" + section.getId(), tiering);
                }
            }
            List<StandView> stands = List.of();
            if (!hall.getStands().isEmpty()) {
                Map<String, List<Long>> members = new LinkedHashMap<>();
                for (var seat : hall.getSeats()) {
                    if (seat.getStandKey() != null && seat.getSurface().getType() != SurfaceType.FLAT) {
                        members.computeIfAbsent(seat.getStandKey(), key -> new ArrayList<>()).add(seat.getId());
                    }
                }
                members.values().forEach(ids -> ids.sort(Long::compareTo));
                Map<String, List<Long>> admission = new LinkedHashMap<>();
                for (var section : hall.getSections()) {
                    if (section.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION && section.surfaceKey() != null) {
                        admission.computeIfAbsent(section.surfaceKey(), key -> new ArrayList<>()).add(section.getId());
                        for (String block : section.additionalSurfaceKeys())
                            admission.computeIfAbsent(block, key -> new ArrayList<>()).add(section.getId());
                    }
                }
                admission.values().forEach(ids -> ids.sort(Long::compareTo));
                // Builder treads are anchored to the physical surface, even for one GA
                // section. Other single-zone layouts can reuse the admission outline.
                stands = hall.getStands().stream().filter(s -> s.tiering().structure() != null
                        || hall.getHallDesign() != null && s.key().startsWith("hall-")
                        || admission.getOrDefault(s.key(), List.of()).size() != 1
                        || hall.getSections().stream().anyMatch(zone -> zone.additionalSurfaceKeys().contains(s.key()) || s.key().equals(zone.surfaceKey())
                                && !s.points().equals(zone.getPoints())))
                        .map(s -> new StandView(s.key(), s.name(), s.points(), s.tiering(),
                                members.getOrDefault(s.key(), List.of()), s.type(), s.steps(),
                                admission.getOrDefault(s.key(), List.of()),
                                s.type() == SurfaceType.FLAT && hall.getSections().stream().anyMatch(section ->
                                        s.key().equals(section.surfaceKey()) && section.getBookingMode() == SectionBookingMode.SEATED),
                                s.type() == SurfaceType.FLAT && s.tiering().base() != null && s.tiering().base() > 0
                                        ? hall.getSections().stream().filter(section -> s.key().equals(section.surfaceKey()))
                                            .map(section -> section.getId()).sorted().toList()
                                        : List.of())).toList();
            }
            if (!"STANDARD".equals(hall.getArchitectureTemplate()) || !hall.getTables().isEmpty()
                    || !settings.isEmpty() || appearance != null || !stands.isEmpty()) {
                objects.add(new SeatingTiers(new TierData(settings, appearance, stands, hall.getArchitectureTemplate(), hall.getVenueStyle(),
                        hall.rendererKey(), hall.rendererVersion(), hall.getStadiumMedia(), hall.getStadiumDesign(),
                        mobileScene(hall))));
            }
        } else if (hall.getHallDesign() != null) {
            var scene = hall.getHallDesign().scene();
            // 2D needs only the wall footprint, never the texture tiles or 3D furniture.
            var outline = new HallDesign.Scene(scene.look(), scene.height(), scene.outline(), List.of(), null, null);
            objects.add(new SeatingTiers(new TierData(Map.of(), null, List.of(), hall.getArchitectureTemplate(),
                    null, null, null, null, null, outline)));
        }
        return objects;
    }

    /** Flutter forwards table IDs and viewerData, but leaves out the builder's table keys. */
    private static HallDesign.Scene mobileScene(HallLayout hall) {
        var design = hall.getHallDesign();
        if (design == null) return null;
        var scene = design.viewerScene();
        var finishes = scene.finishes();
        if (finishes == null || finishes.tables() == null || finishes.tables().isEmpty()) return scene;
        var tables = new LinkedHashMap<String, HallFinishes.Material>();
        for (var table : hall.getTables()) {
            if (table.getId() == null || table.getTableKey() == null) continue;
            var material = finishes.tables().get(table.getTableKey());
            if (material != null) tables.put("table:" + table.getId(), material);
        }
        var mobile = new HallFinishes(finishes.base(), finishes.sections(), finishes.seats(), tables, finishes.lights());
        return new HallDesign.Scene(scene.look(), scene.height(), scene.outline(), scene.props(), scene.textures(),
                scene.chairShapes(), scene.treadFrames(), mobile);
    }

    record StandView(String key, String name, List<PointItem> points, SectionTiering tiering, List<Long> seatIds,
                     SurfaceType type, Integer steps,
                     @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Long> admissionSectionIds,
                     @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean hasSeating,
                     @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Long> flatSectionIds) {}

    record TierData(Map<String, SectionTiering> sections,
                    @JsonInclude(JsonInclude.Include.NON_NULL) VenueAppearance appearance,
                    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<StandView> stands,
                    String architectureTemplate, String baseStyle, String rendererKey, Integer rendererVersion,
                    @JsonInclude(JsonInclude.Include.NON_NULL) StadiumMedia stadiumMedia,
                    @JsonInclude(JsonInclude.Include.NON_NULL) StadiumDesign stadiumDesign,
                    @JsonInclude(JsonInclude.Include.NON_NULL) HallDesign.Scene hallScene) {
        public TierData(Map<String, SectionTiering> sections, VenueAppearance appearance) {
            this(sections, appearance, List.of(), "STANDARD", null, null, null, null, null, null);
        }

        public TierData(Map<String, SectionTiering> sections) {
            this(sections, null);
        }
    }

    /**
     * The v1 Flutter bridge forwards viewerData on objects but only selected fields on sections.
     * A zero footprint keeps fallback plans clear. This type cannot be submitted as a hall object.
     */
    record SeatingTiers(TierData viewerData) implements SeatMapObject {
        @JsonProperty public String objectType() { return "SEATING_TIERS"; }
        @JsonProperty public int layoutWidth() { return 0; }
        @JsonProperty public int layoutDepth() { return 0; }
    }
}
