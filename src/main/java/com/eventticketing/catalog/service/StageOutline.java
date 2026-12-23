package com.eventticketing.catalog.service;

import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.common.exception.BusinessRuleException;

import java.awt.geom.Line2D;
import java.util.HashSet;
import java.util.List;

/** One simple, optionally concave ring. The closing edge is implicit. */
final class StageOutline {
    private StageOutline() {}

    static void validate(List<PointItem> points, int width, int height) {
        if (points == null || points.isEmpty()) return;
        validateRing(points, width, height, "Stage", 512);
    }

    static void validateRing(List<PointItem> points, int width, int height, String subject, int max) {
        int n = points.size();
        if (n < 3 || n > max) {
            throw new BusinessRuleException(subject + " needs 3 to " + max + " corners.");
        }
        var seen = new HashSet<PointItem>();
        for (PointItem p : points) {
            if (p == null || !Double.isFinite(p.x()) || !Double.isFinite(p.y())
                    || p.x() < 0 || p.x() > width || p.y() < 0 || p.y() > height || !seen.add(p)) {
                throw new BusinessRuleException(subject + " corners must be distinct and inside the canvas.");
            }
        }
        if (SectionGeometry.area(points) < 1) {
            throw new BusinessRuleException(subject + " must enclose at least one square pixel.");
        }
        for (int i = 0; i < n; i++) {
            PointItem a = points.get(i), b = points.get((i + 1) % n);
            for (int j = i + 2; j < n; j++) {
                if (i == 0 && j == n - 1) continue;
                PointItem c = points.get(j), d = points.get((j + 1) % n);
                if (Line2D.linesIntersect(a.x(), a.y(), b.x(), b.y(), c.x(), c.y(), d.x(), d.y())) {
                    throw new BusinessRuleException(subject + " edges cannot cross or touch.");
                }
            }
        }
    }
}
