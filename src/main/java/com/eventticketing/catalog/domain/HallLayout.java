package com.eventticketing.catalog.domain;

import com.eventticketing.common.domain.AuditedEntity;
import com.eventticketing.catalog.dto.HallDesign;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.catalog.dto.VenueAppearance;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.TableGenerator;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** A bookable layout belonging to a physical Venue. Event.layout pins this identity. */
@Entity
@Table(name = "hall_layout")
@Getter
@Setter
@NoArgsConstructor
public class HallLayout extends AuditedEntity {
    @Id
    @TableGenerator(name = "layout_ids", table = "layout_sequence", pkColumnName = "seq_name",
            valueColumnName = "last_id", pkColumnValue = "hall_layout", allocationSize = 1)
    @GeneratedValue(strategy = GenerationType.TABLE, generator = "layout_ids")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false, cascade = CascadeType.PERSIST)
    @JoinColumn(name = "hall_id", nullable = false, updatable = false)
    private Venue venue = new Venue();

    // Reserve the layout ID before either insert. A venue and its original
    // layout retain the same public ID even after arbitrary clones are added.
    @PrePersist
    void initializeVenueId() {
        if (venue.getId() == null) venue.setId(id);
    }

    public void setId(Long id) {
        this.id = id;
        initializeVenueId();
    }

    public boolean isOriginalLayout() {
        return java.util.Objects.equals(id, venue.getId());
    }

    @Column(name = "layout_name", nullable = false, length = 100)
    private String layoutName = "Original layout";

    public Venue venue() { return venue; }
    public HallLayout getDefaultLayout() { return venue.getDefaultLayout(); }
    public void setDefaultLayout(HallLayout layout) { venue.setDefaultLayout(layout); }
    public HallType getHallType() { return venue.getHallType(); }
    public void setHallType(HallType type) { venue.setHallType(type); }
    public String getName() { return venue.getName(); }
    public void setName(String name) { venue.setName(name); }
    public String getAddress() { return venue.getAddress(); }
    public void setAddress(String address) { venue.setAddress(address); }
    public List<String> getImageUrls() { return venue.getImageUrls(); }
    public void setImageUrls(List<String> urls) { venue.setImageUrls(urls); }
    public VideoRef getVideoRef() { return venue.getVideoRef(); }
    public void setVideoRef(VideoRef ref) { venue.setVideoRef(ref); }

    /** Non-bookable outline in canvas pixels. Null retains the original stage. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "stage_points", columnDefinition = "json")
    private List<PointItem> stagePoints;

    // Start with the editor's blank canvas, including capacity-only venues.
    @Column(name = "layout_width")
    private Integer layoutWidth = 1384;

    @Column(name = "layout_height")
    private Integer layoutHeight = 850;

    @OneToMany(mappedBy = "layout", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<LayoutSurface> surfaces = new ArrayList<>();

    private LayoutSurface existingFloor() {
        return surfaces.stream().filter(s -> LayoutSurface.FLOOR.equals(s.getKey())).findFirst().orElse(null);
    }

    /** Only for the grid/GA creation wizard and cloning an existing grid. */
    public LayoutSurface gridFloor() {
        var floor = existingFloor();
        if (floor == null) {
            floor = LayoutSurface.floor(this, layoutWidth, layoutHeight);
            surfaces.add(floor);
        }
        return floor;
    }

    public void reconcileFloor() {
        var floor = existingFloor();
        if (floor == null || sections.stream().anyMatch(s -> s.getSurface() == floor)
                || tables.stream().anyMatch(t -> t.getSurface() == floor)
                || seats.stream().anyMatch(s -> s.getSurface() == floor)) return;
        surfaces.remove(floor);
    }

    public void resizeCanvas(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid canvas dimensions.");
        if (java.util.Objects.equals(layoutWidth, width) && java.util.Objects.equals(layoutHeight, height)) return;
        layoutWidth = width;
        layoutHeight = height;
        var floor = existingFloor();
        if (floor == null) return;
        var previous = floor.getPoints();
        floor.setFloorBounds(width, height);
        if (!seated && sections.size() == 1) {
            var ga = sections.getFirst();
            if (ga.getBookingMode() == SectionBookingMode.GENERAL_ADMISSION && ga.getSurface() == floor
                    && ga.getPoints().equals(previous)) {
                ga.setPoints(new ArrayList<>(floor.getPoints()));
            }
        }
    }

    public void setLayoutWidth(Integer width) { resizeCanvas(width, layoutHeight); }
    public void setLayoutHeight(Integer height) { resizeCanvas(layoutWidth, height); }

    /** Keep the V34 wire format. The implicit floor is never sent as another stand. */
    public List<StandItem> getStands() {
        return surfaces.stream().filter(s -> !LayoutSurface.FLOOR.equals(s.getKey()))
                .map(LayoutSurface::asStand).toList();
    }

    public LayoutSurface surface(String key) {
        return surfaces.stream().filter(s -> s.getKey().equals(key)).findFirst().orElseThrow(() ->
                new com.eventticketing.common.exception.BusinessRuleException("Unknown surface in this layout."));
    }

    public void setStands(List<StandItem> items) {
        var keys = new java.util.HashSet<String>();
        keys.add(LayoutSurface.FLOOR);
        for (StandItem item : items) {
            if (item == null || item.key() == null || !keys.add(item.key())) {
                throw new com.eventticketing.common.exception.BusinessRuleException("Each stand needs a distinct key in this layout.");
            }
            LayoutSurface surface = surfaces.stream().filter(s -> s.getKey().equals(item.key()))
                    .findFirst().orElseGet(() -> {
                        LayoutSurface added = new LayoutSurface(this, item.key());
                        surfaces.add(added);
                        return added;
                    });
            surface.update(item);
        }
        surfaces.removeIf(s -> !keys.contains(s.getKey()));
    }

    @Column(name = "venue_style", length = 24)
    private String venueStyle;

    @Column(name = "architecture_template", length = 32, nullable = false)
    private String architectureTemplate = "STANDARD";

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "architecture_template", insertable = false, updatable = false)
    private ArchitectureTemplate architecture;

    public String rendererKey() {
        return architecture == null ? null : architecture.getRendererKey();
    }

    public Integer rendererVersion() {
        return architecture == null ? null : architecture.getRendererVersion();
    }

    /** Preserve the v1 style token for apps that do not read viewerData. */
    public String legacyVenueStyle() {
        String trim = venueStyle != null && venueStyle.endsWith("-SILVER") ? "SILVER" : "GOLD";
        return switch (architectureTemplate) {
            case "CULTURE_PALACE" -> "AUDITORIUM-" + trim;
            case "ROMAN_THEATRE" -> "ROMAN-" + trim;
            default -> venueStyle;
        };
    }

    public void configureArchitecture(String template, String style) {
        if (template != null) architectureTemplate = template;
        else if (style != null && style.startsWith("AUDITORIUM-")) architectureTemplate = "CULTURE_PALACE";
        else if (style != null && style.startsWith("ROMAN-")) architectureTemplate = "ROMAN_THEATRE";
        if (style != null) venueStyle = style.replaceFirst("^(ROMAN|AUDITORIUM)-", "GOLD-");
    }

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "appearance", columnDefinition = "json")
    private VenueAppearance appearance;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "stadium_media", columnDefinition = "json")
    private com.eventticketing.catalog.dto.StadiumMedia stadiumMedia;

    /** Set only while the layout is a stadium made with the stadium builder. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "stadium_design", columnDefinition = "json")
    private com.eventticketing.catalog.dto.StadiumDesign stadiumDesign;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "hall_design", columnDefinition = "json")
    private HallDesign hallDesign;

    // Keep hall_design readable by strict pre-V54 servers. Old writers advance
    // the design revision without updating this column, invalidating stale frames.
    private record Treads(long revision, Map<String, HallDesign.TreadFrame> frames) {}

    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "hall_tread_frames", columnDefinition = "json")
    private Treads hallTreadFrames;

    public HallDesign getHallDesign() {
        if (hallDesign == null || hallTreadFrames == null || hallTreadFrames.revision() != hallDesign.revision()) {
            return hallDesign;
        }
        return hallDesign.withTreadFrames(hallTreadFrames.frames());
    }

    public void setHallDesign(HallDesign design) {
        var frames = design == null ? null : design.scene().treadFrames();
        hallTreadFrames = frames == null || frames.isEmpty() ? null : new Treads(design.revision(), Map.copyOf(frames));
        hallDesign = frames == null ? design : design.withTreadFrames(null);
    }

    public record VideoRef(Type type, String id) {
        public enum Type { YOUTUBE, SERVICE }
    }

    /** Seats, places at chairless tables and general-admission capacities, counted once. */
    @Column(name = "capacity", nullable = false)
    private int capacity;

    @Column(name = "is_seated", nullable = false)
    private boolean seated;


    @Enumerated(EnumType.STRING)
    @Column(name = "numbering_scheme", length = 40)
    private SeatNumberingScheme numberingScheme;

    @OneToMany(mappedBy = "layout", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("rowIndex ASC, seatNumber ASC")
    private List<Seat> seats = new ArrayList<>();

    /** Room decorations, including screens, entrances and gates. */
    @OneToMany(mappedBy = "layout", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<LayoutObject> layoutObjects = new ArrayList<>();

    @OneToMany(mappedBy = "layout", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<VenueTable> tables = new ArrayList<>();

    /** The editor and mobile APIs still use a single ordered list for all visible elements. */
    public List<LayoutElement> getLayoutElements() {
        return Stream.<LayoutElement>concat(layoutObjects.stream(), tables.stream())
                .sorted(Comparator.comparing(LayoutElement::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();
    }

    /** First-class hall sections (dynamic name/price/mode/capacity/geometry). */
    @OneToMany(mappedBy = "layout", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<Section> sections = new ArrayList<>();

    public void addSeat(Seat seat) {
        seat.setLayout(this);
        this.seats.add(seat);
    }

    public void addLayoutObject(LayoutObject layoutObject) {
        layoutObject.setLayout(this);
        this.layoutObjects.add(layoutObject);
    }

    public void addTable(VenueTable table) {
        table.setLayout(this);
        this.tables.add(table);
    }

    public void addSection(Section section) {
        section.setLayout(this);
        this.sections.add(section);
    }
}
