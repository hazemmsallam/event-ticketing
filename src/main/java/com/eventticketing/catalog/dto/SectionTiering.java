package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;
import java.util.Map;

/** One-based step elevations. TERRACE supplies every level of a general-admission band. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SectionTiering(
        String mode,
        String setting,
        @JsonDeserialize(using = WholeNumber.class) Integer angle,
        @JsonDeserialize(using = WholeNumber.class) Integer rise,
        @JsonDeserialize(using = WholeNumber.class) Integer base,
        @JsonDeserialize(contentUsing = WholeNumber.class) Map<String, Integer> heights,
        String structure
) {
    public SectionTiering(String mode, String setting, Integer angle, Integer rise, Integer base,
                          Map<String, Integer> heights) {
        this(mode, setting, angle, rise, base, heights, null);
    }

    public SectionTiering {
        if ("TIERED".equals(mode) && setting == null) setting = "INDOOR";
    }

    /** Do not let Jackson silently truncate a fractional rise, direction or level override. */
    public static final class WholeNumber extends JsonDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Integer.class, "Expected an integer tier measurement.");
            }
            return parser.getIntValue();
        }
    }
}
