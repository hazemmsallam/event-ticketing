package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

/** Complete, immutable viewer preferences. Every asset is chosen by the viewer from these presets. */
public record VenueAppearance(Finish finish, Trim trim, Lighting lighting, int intensity,
                              Upholstery upholstery, Stage stage) {
    public enum Finish { ORIGINAL, GOLD, ROSE, NIGHT }
    public enum Trim { ORIGINAL, GOLD, SILVER }
    public enum Lighting { ORIGINAL, WARM, COOL, CONCERT }
    public enum Upholstery { SECTION, BURGUNDY, NAVY, EMERALD }
    public enum Stage { ORIGINAL, VELVET, MIDNIGHT, IVORY }

    public VenueAppearance {
        if (finish == null || trim == null || lighting == null || upholstery == null || stage == null
                || intensity < 50 || intensity > 150) {
            throw new IllegalArgumentException("Choose all presets and an intensity from 50 to 150.");
        }
    }

    // Reject unknown keys, numeric enum ordinals and coerced or fractional intensity values.
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static VenueAppearance from(JsonNode profile) {
        var intensity = profile.path("intensity");
        if (!profile.isObject() || profile.size() != 6
                || !intensity.isIntegralNumber() || !intensity.canConvertToInt()) {
            throw new IllegalArgumentException("Expected a complete appearance profile with integer intensity.");
        }
        return new VenueAppearance(Finish.valueOf(profile.path("finish").asText("")),
                Trim.valueOf(profile.path("trim").asText("")), Lighting.valueOf(profile.path("lighting").asText("")),
                intensity.intValue(), Upholstery.valueOf(profile.path("upholstery").asText("")),
                Stage.valueOf(profile.path("stage").asText("")));
    }
}
