package com.eventticketing.catalog.domain;

import com.eventticketing.common.domain.BaseEntity;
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
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "hall")
@Getter
@Setter
@NoArgsConstructor
public class Hall extends BaseEntity {
    // The first layout doubles as the venue record, preserving all pre-V31 references.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "layout_parent_id")
    private Hall layoutParent;

    @Column(name = "layout_name", nullable = false, length = 100)
    private String layoutName = "Original layout";

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "default_layout_id")
    private Hall defaultLayout;

    public Hall venue() {
        return layoutParent == null ? this : layoutParent;
    }

    /** Only used when choosing a layout. Existing events never follow this pointer. */
    public Hall preferredLayout() {
        Hall root = venue();
        return root.getDefaultLayout() == null ? root : root.getDefaultLayout();
    }

    /** Non-bookable outline in canvas pixels. Null retains the original stage. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "stage_points", columnDefinition = "json")
    private List<PointItem> stagePoints;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "stands", columnDefinition = "json")
    private List<StandItem> stands;

    public List<StandItem> getStands() {
        return stands == null ? List.of() : stands;
    }

    @Column(name = "venue_style", length = 24)
    private String venueStyle;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "appearance", columnDefinition = "json")
    private VenueAppearance appearance;

    /** Ordered local upload paths. Existing halls may have no gallery. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "image_urls", columnDefinition = "json")
    private List<String> imageUrls;

    public List<String> getImageUrls() {
        return imageUrls == null ? List.of() : List.copyOf(imageUrls);
    }

    public record VideoRef(Type type, String id) {
        public enum Type { YOUTUBE, SERVICE }
    }

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "video_ref", columnDefinition = "json")
    private VideoRef videoRef;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "address")
    private String address;

    /** Seats, places at chairless tables and general-admission capacities, counted once. */
    @Column(name = "capacity", nullable = false)
    private int capacity;

    @Column(name = "is_seated", nullable = false)
    private boolean seated;


    @Enumerated(EnumType.STRING)
    @Column(name = "numbering_scheme", length = 40)
    private SeatNumberingScheme numberingScheme;

    @Column(name = "layout_width")
    private Integer layoutWidth;

    @Column(name = "layout_height")
    private Integer layoutHeight;

    @OneToMany(mappedBy = "hall", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("rowIndex ASC, seatNumber ASC")
    private List<Seat> seats = new ArrayList<>();

    /** Room decorations and configured tables, separate from their optional chairs. */
    @OneToMany(mappedBy = "hall", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<LayoutObject> layoutObjects = new ArrayList<>();

    /** First-class hall sections (dynamic name/price/mode/capacity/geometry). */
    @OneToMany(mappedBy = "hall", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<Section> sections = new ArrayList<>();

    public void addSeat(Seat seat) {
        seat.setHall(this);
        this.seats.add(seat);
    }

    public void addLayoutObject(LayoutObject layoutObject) {
        layoutObject.setHall(this);
        this.layoutObjects.add(layoutObject);
    }

    public void addSection(Section section) {
        section.setHall(this);
        this.sections.add(section);
    }
}
