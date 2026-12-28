package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.common.exception.BusinessRuleException;

import java.util.Map;
import java.util.regex.Pattern;

/** Shared constraints for hall edits and reusable section presets. */
final class TieredSeating {
    private static final Pattern LEVEL = Pattern.compile("[1-9][0-9]{0,3}");

    private TieredSeating() {}

    static SectionTiering reconcile(SectionBookingMode booking, SectionTiering previous, SectionTiering requested) {
        validate(booking, requested);
        // A legacy client may omit the profile. Keep it only if the booking
        // mode still describes the same kind of inventory.
        if (requested == null) {
            var compatibleMode = isTerrace(previous)
                    ? SectionBookingMode.GENERAL_ADMISSION : SectionBookingMode.SEATED;
            return booking == compatibleMode ? previous : null;
        }
        if (isTerrace(requested)) return requested;
        if (booking != SectionBookingMode.SEATED) return null;
        if ("AUTO".equals(requested.mode())) return null;
        if ("FLAT".equals(requested.mode())) return new SectionTiering("FLAT", null, null, null, null, null);
        return requested;
    }

    static boolean isTerrace(SectionTiering options) {
        return options != null && "TERRACE".equals(options.mode());
    }

    static void validate(SectionBookingMode booking, SectionTiering options) {
        if (options == null) return;
        if (options.structure() != null) {
            if (!"SOLID".equals(options.structure()) && !"SUSPENDED".equals(options.structure())) {
                throw new BusinessRuleException("Choose SOLID or SUSPENDED for the surface.");
            }
            // A suspended slab has a 45 cm fascia at 24 layout units per metre.
            if ("SUSPENDED".equals(options.structure()) && (options.base() == null || options.base() < 12
                    || options.heights() != null && options.heights().values().stream()
                        .anyMatch(height -> height == null || height < options.base()))) {
                throw new BusinessRuleException("Raise the suspended surface above its 45 cm slab.");
            }
        }
        if (isTerrace(options)) {
            validateTerrace(booking, options);
            return;
        }
        boolean tiered = "TIERED".equals(options.mode());
        if (!tiered && !"FLAT".equals(options.mode()) && !"AUTO".equals(options.mode())) {
            throw new BusinessRuleException("Choose TIERED, TERRACE, FLAT or AUTO for section seating.");
        }
        if (booking != SectionBookingMode.SEATED && tiered) {
            throw new BusinessRuleException("Tiered seating requires a seated section.");
        }
        if (options.setting() != null && !"INDOOR".equals(options.setting()) && !"OUTDOOR".equals(options.setting())) {
            throw new BusinessRuleException("Choose INDOOR or OUTDOOR for the stand.");
        }
        if (tiered || options.angle() != null) check("angle", options.angle(), -180, 180);
        if (tiered || options.rise() != null) check("rise", options.rise(), 1, 40);
        if (tiered || options.base() != null) check("base", options.base(), 0, 200);
        Map<String, Integer> heights = options.heights();
        if (heights == null) return;
        for (var override : heights.entrySet()) {
            String level = override.getKey();
            if (level == null || !LEVEL.matcher(level).matches() || Integer.parseInt(level) > 5000) {
                throw new BusinessRuleException("Tier levels must be numbered from 1 to 5000.");
            }
            check("height", override.getValue(), 0, 300);
        }
    }

    private static void validateTerrace(SectionBookingMode booking, SectionTiering options) {
        Integer angle = options.angle();
        boolean indoor = "INDOOR".equals(options.setting()) && angle != null && angle == 0;
        boolean outdoor = "OUTDOOR".equals(options.setting()) && angle != null && Math.abs(angle) == 180;
        if (booking != SectionBookingMode.GENERAL_ADMISSION || !(indoor || outdoor)) {
            throw new BusinessRuleException("A terrace requires general admission with INDOOR at 0 degrees "
                    + "or OUTDOOR at 180 or -180 degrees.");
        }
        check("base", options.base(), 0, 200);
        check("rise", options.rise(), 1, 40);
        // A terrace has no seat rows from which to infer the number of steps.
        var heights = options.heights();
        if (heights == null || heights.isEmpty() || heights.size() > 30) {
            throw new BusinessRuleException("Provide heights for 1 to 30 terrace levels.");
        }
        int previous = -1;
        for (int i = 1; i <= heights.size(); i++) {
            Integer height = heights.get(Integer.toString(i));
            if (height == null || height <= previous || height > 300) {
                throw new BusinessRuleException("Terrace levels must start at 1 with consecutive numbers "
                        + "and increasing heights between 0 and 300.");
            }
            previous = height;
        }
    }

    private static void check(String field, Integer value, int min, int max) {
        if (value == null || value < min || value > max) {
            throw new BusinessRuleException("Tier " + field + " must be between " + min + " and " + max + ".");
        }
    }
}
