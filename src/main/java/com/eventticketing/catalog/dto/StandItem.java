package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.SurfaceType;
import com.eventticketing.common.exception.BusinessRuleException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.LinkedHashMap;
import java.util.List;

/** Physical, layout-local structure. Seat IDs and prices belong to the seat and event respectively. */
public record StandItem(
        @NotNull @Pattern(regexp = "[A-Za-z0-9:_-]{1,64}") String key,
        @NotBlank @Size(max = 120) String name,
        @NotNull @Size(min = 3, max = 2000) List<@NotNull PointItem> points,
        @NotNull SectionTiering tiering,
        SurfaceType type,
        Integer steps,
        /** Explicit editor intent for a draft conversion, never persisted as inventory state. */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
        boolean empty
) {
    public StandItem {
        if (type == null) type = SurfaceType.TIERED;
    }

    public StandItem(String key, String name, List<PointItem> points, SectionTiering tiering) {
        this(key, name, points, tiering, SurfaceType.TIERED, null);
    }

    public StandItem(String key, String name, List<PointItem> points, SectionTiering tiering,
                     SurfaceType type, Integer steps) {
        this(key, name, points, tiering, type, steps, false);
    }

    /** Legacy viewers use a full TERRACE profile because GA has no chair rows to count. */
    public SectionTiering admissionTiering() {
        if (type == SurfaceType.FLAT) return null;
        if (steps == null || steps < 1 || steps > 30) {
            throw new BusinessRuleException("Specify 1–30 levels for an admission or empty stand.");
        }
        var heights = new LinkedHashMap<String, Integer>();
        int previous = -1;
        for (int i = 1; i <= steps; i++) {
            String level = Integer.toString(i);
            int height = tiering.base() + (i - 1) * tiering.rise();
            if (tiering.heights() != null) height = tiering.heights().getOrDefault(level, height);
            if (height <= previous || height > 300) {
                throw new BusinessRuleException("Use ascending surface heights between 0 and 300.");
            }
            heights.put(level, height);
            previous = height;
        }
        return new SectionTiering("TERRACE", tiering.setting(), tiering.angle(), tiering.rise(), tiering.base(), heights);
    }
}
