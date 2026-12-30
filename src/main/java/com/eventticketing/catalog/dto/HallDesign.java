package com.eventticketing.catalog.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;

/** Version 2 only persists architecture. Version 1 recipes are read for their visual settings. */
public record HallDesign(
        @Min(1) @Max(2) int version, @Min(0) long revision,
        @Valid @NotNull State state,
        @NotNull @Size(min=3,max=128) List<@NotNull @Valid Corner> ring,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Size(max=500) Map<@Pattern(regexp=SLOT) String, @NotBlank @Size(max=80) String> sections,
        @Valid @NotNull Scene scene) {
    private static final String CUSTOM = "s[1-9][0-9]{0,5}";
    private static final String ZONE = "(floor|rear|left|right|balc|" + CUSTOM + ")";
    private static final String SLOT = ZONE + "-[0-9]{1,3}-[0-9]{1,2}";
    private static final String REGION = ZONE + "|" + SLOT;
    private static final String CHAIR = SLOT + ":[0-9]{1,3}:[0-9]{1,4}";
    public record Offset(@Min(-100) @Max(100) double x, @Min(-100) @Max(100) double z) {}
    public record Transform(@Min(-100) @Max(100) double dx, @Min(-100) @Max(100) double dz,
                            @Min(-180) @Max(180) double turn,
                            @DecimalMin("0.2") @Max(4) double sx, @DecimalMin("0.2") @Max(4) double sz,
                            @Min(-75) @Max(75) double taper,
                            @Size(min=4,max=4) List<@NotNull @Valid Offset> corners) {}
    public record Chair(@Min(-100) @Max(100) double dx, @Min(-100) @Max(100) double dz,
                        @Min(-180) @Max(180) double turn, boolean removed) {}
    public record Numbering(@NotBlank @Size(max=8) String prefix, @Min(1) @Max(99999) int first,
                            boolean vertical, boolean right, boolean back) {}
    public record Precision(
            @NotNull @Size(max=1505) Map<@Pattern(regexp=REGION) String, @NotNull @Valid Transform> shapes,
            @NotNull @Size(max=5000) Map<@Pattern(regexp=CHAIR) String, @NotNull @Valid Chair> chairs,
            @NotNull @Size(max=500) Map<@Pattern(regexp=SLOT) String, @NotNull @Valid Numbering> numbers) {}
    private static final String ITEM = "door|exit|window|column|inner|cabin|stairs|speaker|screen|bar|dance|desk|desk2|plant|sofa";
    public record Corner(@Min(-100) @Max(100) double x, @Min(-100) @Max(100) double z,
                         @Min(-4) @Max(4) double b) {}
    public record Stage(@NotNull @Pattern(regexp="plain|walk|half|disc|kosha|none") String form,
                        @Min(5) @Max(22) int w, @Min(-30) @Max(30) double u, @Min(-30) @Max(30) double v) {}
    public record Item(@NotNull @Pattern(regexp=ITEM) String type,
                       @Min(-30) @Max(30) double u, @Min(-30) @Max(30) double v,
                       @Min(-10000) @Max(10000) double r, @DecimalMin("0.5") @Max(2) double s) {}
    public record Options(@Size(max=35) String name, @Min(1) @Max(50000) Integer qty,
                          @Min(4) @Max(8) Integer guests, @Pattern(regexp="seat|group|table") String policy,
                          @Pattern(regexp="#[0-9a-fA-F]{6}") String color,
                          @Pattern(regexp="round|square|armchair") String chairShape,
                          @Min(38) @Max(60) Integer widthCm, @Min(43) @Max(150) Integer pitchCm) {
        @AssertTrue(message="Leave at least 5 cm between chairs.")
        @com.fasterxml.jackson.annotation.JsonIgnore
        public boolean isSpacingValid() {
            return (pitchCm == null ? 55 : pitchCm) >= (widthCm == null ? 44 : widthCm) + 5;
        }
    }
    /** Independent builder surfaces. Legacy template flags only describe the original template. */
    public record Surface(@NotBlank @Size(max=50) String name,
                          @NotNull @Pattern(regexp="flat|tiered|curved") String type,
                          @Min(-100) @Max(100) double x, @Min(-100) @Max(100) double z,
                          @Min(-180) @Max(180) int angle,
                          @Min(2) @Max(100) double width, @Min(1) @Max(30) int rows,
                          @Min(1) @Max(24) int cols, @Min(5) @Max(60) int riseCm,
                          @Min(0) @Max(800) int baseCm) {
        @AssertTrue(message="Check the surface width, section count and final tier height.")
        @com.fasterxml.jackson.annotation.JsonIgnore
        public boolean isGridValid() {
            return width >= 2 * cols && ("flat".equals(type) ||
                    (Math.round(baseCm*.24) + (rows-1)*Math.round(riseCm*.24) <= 300
                    && baseCm+(rows-1)*riseCm <= 1250));
        }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record State(
            @NotNull @Pattern(regexp="rect|cut|el|te|yu|hex|fan|arc|oval|round|free") String shape,
            @Min(1) @Max(100) double w, @Min(1) @Max(100) double l, @Min(4) @Max(14) int h,
            @Pattern(regexp="line|bow|ring") String rows,
            @Pattern(regexp="line|bow|ring") String was,
            @Min(1) @Max(8) Integer cols, @Min(3) @Max(14) Integer per,
            Boolean floor, Boolean rear, Boolean side, Boolean balc,
            @NotNull @Pattern(regexp="classic|luxe|theatre|expo") String look,
            @Valid @NotNull Stage stage,
            @NotNull @Size(max=256) List<@NotNull @Valid Item> items,
            @Size(max=1500) Map<@Pattern(regexp=SLOT) String,
                    @NotNull @Pattern(regexp="void|off|ga|table|num") String> kindOf,
            @Size(max=1500) Map<@Pattern(regexp=SLOT) String, @NotNull @Valid Options> info,
            @Valid Precision precision,
            @Size(max=500) Map<@Pattern(regexp=CUSTOM) String,@NotNull @Valid Surface> surfaces,
            @Min(0) @Max(999999) Integer lastSurface) {
        public State {
            // Older JSON recipes bundled presentation and spacing in a content type.
            // Preserve their exact grid without touching seat IDs, prices or labels.
            if (kindOf != null && info != null && kindOf.containsValue("vip")) {
                kindOf = new LinkedHashMap<>(kindOf);
                info = new LinkedHashMap<>(info);
                for (var entry : kindOf.entrySet()) {
                    if (!"vip".equals(entry.getValue())) continue;
                    entry.setValue("num");
                    var old = info.get(entry.getKey());
                    info.put(entry.getKey(), new Options(old == null ? null : old.name(),
                            old == null ? null : old.qty(), old == null ? null : old.guests(),
                            old == null ? null : old.policy(), "#d4537e", "round", 52, 74));
                }
            }
        }
    }
    public record Prop(@NotNull @Pattern(regexp=ITEM) String type,
                       @Min(0) @Max(12000) double x, @Min(0) @Max(12000) double y,
                       @Min(-10000) @Max(10000) double r, @DecimalMin("0.5") @Max(2) double s,
                       boolean on, @Min(0) @Max(100) double half) {}
    /** Pixel offsets in the local frame of the first surface corner. Zero inner radius means straight. */
    public record TreadFrame(@Min(-60000) @Max(60000) double dx, @Min(-60000) @Max(60000) double dy,
                             @Min(0) @Max(50000) double inner, @Min(1) @Max(12000) double pitch,
                             @Min(-4) @Max(4) double turn) {}

    public record Scene(@NotNull @Pattern(regexp="classic|luxe|theatre|expo") String look,
                        @Min(4) @Max(20) double height,
                        @NotNull @Size(min=3,max=2000) List<@NotNull PointItem> outline,
                        @NotNull @Size(max=256) List<@NotNull @Valid Prop> props,
                        @Size(max=2) Map<@Pattern(regexp="floor|wall") String,
                                @NotBlank @Size(max=65536) String> textures,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                        @Size(max=500) Map<@NotBlank @Size(max=120) String,
                            @NotNull @Pattern(regexp="round|square|armchair") String> chairShapes,
                        @JsonInclude(JsonInclude.Include.NON_EMPTY)
                        @Size(max=500) Map<@Pattern(regexp="hall-[a-z0-9-]{1,59}") String,
                            @NotNull @Valid TreadFrame> treadFrames,
                        @JsonInclude(JsonInclude.Include.NON_NULL) @Valid HallFinishes finishes) {
        public Scene(String look, double height, List<PointItem> outline, List<Prop> props,
                     Map<String, String> textures, Map<String, String> chairShapes) {
            this(look, height, outline, props, textures, chairShapes, null);
        }

        public Scene(String look, double height, List<PointItem> outline, List<Prop> props,
                     Map<String, String> textures, Map<String, String> chairShapes,
                     Map<String, TreadFrame> treadFrames) {
            this(look, height, outline, props, textures, chairShapes, treadFrames, null);
        }

        // Only small JPEG tiles travel with the scene. No external URLs or SVG.
        @AssertTrue(message="Invalid material. Use a JPEG tile up to 256 pixels.")
        @com.fasterxml.jackson.annotation.JsonIgnore
        public boolean isTextureDataValid() {
            return textures == null || (textures.size() <= 2 && textures.values().stream().allMatch(Scene::validTile));
        }
        private static boolean validTile(String data) {
            if (data == null || data.length() > 65536 || !data.startsWith("/9j/")) return false;
            try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(data)))) {
                var reader = ImageIO.getImageReadersByFormatName("jpeg").next();
                try {
                    reader.setInput(in);
                    return reader.getWidth(0) <= 256 && reader.getHeight(0) <= 256 && reader.read(0) != null;
                } finally {
                    reader.dispose();
                }
            } catch (java.io.IOException | RuntimeException invalid) {
                return false;
            }
        }
    }

    public HallDesign withTreadFrames(Map<String, TreadFrame> frames) {
        var updated = new Scene(scene.look(), scene.height(), scene.outline(), scene.props(),
                scene.textures(), scene.chairShapes(), frames, scene.finishes());
        return new HallDesign(version, revision, state, ring, sections, updated);
    }

    public Scene viewerScene() {
        if (version == 2 || sections == null || state.kindOf() == null || state.info() == null) return scene;
        var shapes = new LinkedHashMap<String,String>();
        sections.forEach((key, name) -> {
            var options = state.info().get(key);
            if ("num".equals(state.kindOf().get(key)) && options != null && options.chairShape() != null) {
                shapes.put(name, options.chairShape());
            }
        });
        return new Scene(scene.look(), scene.height(), scene.outline(), scene.props(), scene.textures(),
                shapes, scene.treadFrames(), scene.finishes());
    }

    public HallDesign architecture() {
        State room = new State(state.shape(), state.w(), state.l(), state.h(), null, null,
                null, null, null, null, null, null, state.look(), state.stage(), state.items(),
                null, null, null, null, null);
        return new HallDesign(2, revision, room, ring, null, viewerScene());
    }

    public HallDesign nextRevision() {
        var room = architecture();
        return new HallDesign(2, Math.incrementExact(revision), room.state(), ring, null, room.scene());
    }
}
