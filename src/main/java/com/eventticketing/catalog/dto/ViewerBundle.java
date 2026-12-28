package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Profile names are read once from the same build-owned registry as viewer/pack-mobile.cjs. */
public final class ViewerBundle {
    private ViewerBundle() {}

    private static final String REGISTRY = "/venue-viewer/profiles-v1.json";
    private static final Set<String> SCENES = loadScenes();

    private record Renderer(String key, List<String> assets) {}
    private record Registry(List<String> plan, List<String> scene, List<Renderer> renderers) {}

    private static Set<String> loadScenes() {
        try (var input = ViewerBundle.class.getResourceAsStream(REGISTRY)) {
            if (input == null) throw new IllegalStateException("Missing release registry " + REGISTRY);
            Registry registry = new ObjectMapper().readValue(input, Registry.class);
            var keys = new HashSet<String>();
            for (Renderer renderer : registry.renderers()) {
                String key = renderer.key();
                if (key == null || !key.matches("[a-z][a-z0-9-]{0,47}") || "plan".equals(key)
                        || !keys.add(key)) {
                    throw new IllegalStateException("Invalid or duplicate v1 viewer profile");
                }
            }
            if (keys.isEmpty() || registry.plan().isEmpty() || registry.scene().isEmpty()) {
                throw new IllegalStateException("Incomplete release registry " + REGISTRY);
            }
            return Set.copyOf(keys);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read release registry " + REGISTRY, e);
        }
    }

    public static boolean supports(String profile) {
        return "plan".equals(profile) || (profile != null && SCENES.contains(profile));
    }

    public static String select(boolean starts3d, boolean switchable, String renderer, Integer version) {
        if (!starts3d && !switchable) return "plan";
        return Integer.valueOf(1).equals(version) && renderer != null && SCENES.contains(renderer)
                ? renderer : null;
    }
}
