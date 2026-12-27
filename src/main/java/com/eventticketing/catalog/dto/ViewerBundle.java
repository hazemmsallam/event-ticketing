package com.eventticketing.catalog.dto;

import java.util.Set;

/** Names of packaged mobile releases, shared by the seat map and download route. */
public final class ViewerBundle {
    private ViewerBundle() {}

    private static final Set<String> SCENES = Set.of("standard", "custom", "roman", "auditorium",
            "ballroom", "stadium", "custom-stadium", "custom-hall");

    public static boolean supports(String profile) {
        return "plan".equals(profile) || (profile != null && SCENES.contains(profile));
    }

    public static String select(boolean starts3d, boolean switchable, String renderer, Integer version) {
        if (!starts3d && !switchable) return "plan";
        return Integer.valueOf(1).equals(version) && renderer != null && SCENES.contains(renderer)
                ? renderer : null;
    }
}
