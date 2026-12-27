package com.eventticketing.catalog.service;

import com.eventticketing.catalog.dto.PointItem;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HallStandsTest {
    @Test
    void fanDividerCanShareSlopingWallWithoutAllowingARealOverhang() {
        // Actual coordinates of the fifth zone of a four-column fan layout.
        var surface = SectionGeometry.sectionArea(List.of(
                new PointItem(197.5986417657046, 248.39999999999998),
                new PointItem(618.4013582342955, 248.39999999999998),
                new PointItem(746.4000000000001, 681.6827586206898),
                new PointItem(746.4000000000001, 726),
                new PointItem(69.60000000000001, 726),
                new PointItem(69.60000000000001, 681.6827586206896)));
        var zone = SectionGeometry.sectionArea(List.of(
                new PointItem(147.2597623089983, 418.7999999999999),
                new PointItem(223.20000000000002, 418.79999999999995),
                new PointItem(223.20000000000002, 555.5999999999999),
                new PointItem(106.84685908319184, 555.5999999999999)));
        assertThat(HallStands.extendsBeyondSurface(zone, surface)).isFalse();
        zone.transform(java.awt.geom.AffineTransform.getTranslateInstance(-.01, 0));
        assertThat(HallStands.extendsBeyondSurface(zone, surface)).isTrue();
    }
}
