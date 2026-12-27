package com.eventticketing.reservation;

import com.eventticketing.catalog.domain.SurfaceType;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.StandItem;

import java.util.List;

final class BookingLayouts {
    private BookingLayouts() {}

    static StandItem floor() {
        return flat("floor", "Floor", 900, 0, 380);
    }

    static StandItem flat(String key, String name, int width, int top, int bottom) {
        return new StandItem(key, name, List.of(
                new PointItem(0, top), new PointItem(width, top),
                new PointItem(width, bottom), new PointItem(0, bottom)),
                new SectionTiering("FLAT", null, null, null, null, null), SurfaceType.FLAT, 0);
    }

    static StandItem standingArea(boolean tiered) {
        var outline = List.of(new PointItem(100, 400), new PointItem(600, 400),
                new PointItem(600, 520), new PointItem(100, 520));
        return tiered
                ? new StandItem("standing", "Upper", outline,
                        new SectionTiering("TIERED", "INDOOR", 0, 10, 30, null), SurfaceType.TIERED, 4)
                : new StandItem("standing", "Standing", outline,
                        new SectionTiering("FLAT", null, null, null, null, null), SurfaceType.FLAT, 0);
    }
}
