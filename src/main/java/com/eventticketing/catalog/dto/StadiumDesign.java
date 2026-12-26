package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The choices made in the stadium builder. The 3D viewer derives the whole building from them,
 * so only the choices are kept. Stands, sections and seats are saved as in any other layout.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StadiumDesign(int version, String shape, boolean track, Map<String, Side> sides,
                            Map<String, String> kinds, Map<String, String> blocks,
                            Map<String, String> widths, Map<String, String> cuts,
                            Map<String, String> colors) {

    /** One side of the building: blocks in a tier, tiers, rows in a tier and whether it has a roof. */
    public record Side(int blocks, int tiers, int rows, boolean roof) {
        public Side {
            require(blocks >= 1 && blocks <= 14 && tiers >= 0 && tiers <= 3 && rows >= 4 && rows <= 20);
        }
    }

    private static final Set<String> SIDES = Set.of("n", "e", "s", "w");
    private static final Pattern RUN = Pattern.compile("n|e|s|w|ne|es|ws|nw");
    /** Side, tier and place along the side, such as n-0-3. */
    private static final Pattern BLOCK = Pattern.compile("(n|e|s|w|ne|es|ws|nw)-[0-2]-(\\d|1[0-3])");
    private static final Set<String> KINDS = Set.of("seats", "vip", "ga", "none");
    private static final Set<String> WIDTHS = Set.of("narrow", "wide");
    private static final Set<String> CUTS = Set.of("up", "down", "half");
    private static final Pattern COLOR_OF = Pattern.compile("n|e|s|w|corner|vip");
    private static final Pattern COLOR = Pattern.compile("#[0-9a-f]{6}");

    public StadiumDesign {
        require(version == 1 && shape != null && List.of("oval", "round", "four").contains(shape));
        require(sides != null && sides.keySet().equals(SIDES));
        sides.values().forEach(side -> require(side != null));
        sides = Collections.unmodifiableMap(new TreeMap<>(sides));
        kinds = checked(kinds, RUN, KINDS::contains);
        blocks = checked(blocks, BLOCK, KINDS::contains);
        widths = checked(widths, BLOCK, WIDTHS::contains);
        cuts = checked(cuts, BLOCK, CUTS::contains);
        colors = colors == null || colors.isEmpty() ? null
                : checked(colors, COLOR_OF, color -> COLOR.matcher(color).matches());
    }

    private static Map<String, String> checked(Map<String, String> choices, Pattern key, Predicate<String> value) {
        if (choices == null) return Map.of();
        choices.forEach((k, v) -> require(key.matcher(k).matches() && v != null && value.test(v)));
        return Collections.unmodifiableMap(new TreeMap<>(choices));
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid stadium design.");
    }
}
