package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Optional 3D furniture finishes and lighting for a custom hall layout. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HallFinishes(
        @NotNull @Valid Material base,
        @Size(max = 500) Map<@NotBlank @Size(max = 120) String, @NotNull @Valid Material> sections,
        // Saved labels and table keys remain stable when cloning a layout with new row IDs.
        @Size(max = 500) Map<@NotBlank @Size(max = 120) String, @NotNull @Valid Material> seats,
        @Size(max = 500) Map<@NotBlank @Size(max = 120) String, @NotNull @Valid Material> tables,
        @Size(max = 6) List<@NotNull @Valid Spot> lights
) {
    public HallFinishes(Material base, Map<String, Material> sections, List<Spot> lights) {
        this(base, sections, null, null, lights);
    }

    public record Material(
            @NotNull @Pattern(regexp = "velvet|leather|weave") String chair,
            @NotNull @Pattern(regexp = "#[0-9a-fA-F]{6}") String upholstery,
            @NotNull @Pattern(regexp = "gold|chrome|walnut|black") String frame,
            @NotNull @Pattern(regexp = "satin|linen|damask") String table,
            @NotNull @Pattern(regexp = "#[0-9a-fA-F]{6}") String cloth,
            @NotNull @JsonDeserialize(using = Toggle.class) Boolean flowers,
            @NotNull @JsonDeserialize(using = Toggle.class) Boolean settings,
            @NotNull @JsonDeserialize(using = Toggle.class) Boolean candles
    ) {}

    /** Source and target use layout pixels in the plane and metres above the floor for z and tz. */
    public record Spot(
            @NotNull @Min(0) @Max(12000) @JsonDeserialize(using = Measurement.class) Double x,
            @NotNull @Min(0) @Max(12000) @JsonDeserialize(using = Measurement.class) Double y,
            @NotNull @DecimalMin("0.1") @Max(20) @JsonDeserialize(using = Measurement.class) Double z,
            @NotNull @Min(0) @Max(12000) @JsonDeserialize(using = Measurement.class) Double tx,
            @NotNull @Min(0) @Max(12000) @JsonDeserialize(using = Measurement.class) Double ty,
            @NotNull @Min(0) @Max(20) @JsonDeserialize(using = Measurement.class) Double tz,
            @NotNull @Min(0) @Max(100) @JsonDeserialize(using = Measurement.class) Double power,
            @NotNull @Min(10) @Max(70) @JsonDeserialize(using = Measurement.class) Double angle,
            @NotNull @Min(2300) @Max(7500) @JsonDeserialize(using = Measurement.class) Double temp
    ) {}

    public static final class Measurement extends JsonDeserializer<Double> {
        @Override
        public Double deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.currentToken().isNumeric() || !Double.isFinite(parser.getDoubleValue())) {
                return context.reportInputMismatch(Double.class, "Expected a finite spotlight measurement.");
            }
            return parser.getDoubleValue();
        }
    }

    public static final class Toggle extends JsonDeserializer<Boolean> {
        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            return parser.getBooleanValue();
        }
    }
}
