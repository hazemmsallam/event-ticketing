package com.eventticketing.catalog.domain;

import com.eventticketing.catalog.dto.VenueAppearance;
import com.eventticketing.common.domain.BaseEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Entity
@Table(name = "event")
@Getter
@Setter
@NoArgsConstructor
public class Event extends BaseEntity {
    @ElementCollection
    @CollectionTable(name="event_seat_block", joinColumns=@JoinColumn(name="event_id"))
    @Column(name="seat_id", nullable=false)
    private Set<Long> blockedSeatIds = new LinkedHashSet<>();


    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "description", length = 2000)
    private String description;

    @Column(name = "category", length = 80)
    private String category;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "tagline", length = 200)
    private String tagline;

    @Column(name = "featured", nullable = false)
    private boolean featured = false;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "event_tag", joinColumns = @JoinColumn(name = "event_id"))
    @Column(name = "tag", length = 60, nullable = false)
    private Set<String> tags = new LinkedHashSet<>();

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(name = "end_at", nullable = false)
    private Instant endAt;

    /** The sales window excludes the end instant, even while the event stays published. */
    public boolean hasEnded(Instant now) {
        return endAt != null && !now.isBefore(endAt);
    }

    public boolean openForBookingAt(Instant now) {
        return status == EventStatus.PUBLISHED && !hasEnded(now);
    }

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private EventStatus status = EventStatus.DRAFT;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organizer_id", nullable = false)
    private Organizer organizer;

    /** Pinned layout, including its own section and seat IDs. Use layout.venue() for shared metadata. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layout_id", nullable = false)
    private HallLayout layout;

    /** Null means the configured server default, independent of venue capacity. */
    @Column(name = "max_tickets_per_booking")
    private Integer maxTicketsPerBooking;

    @Column(name = "seat_map_3d", nullable = false)
    private boolean seatMap3d;

    @Column(name = "allow_view_switch", nullable = false)
    private boolean allowViewSwitch;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "appearance", columnDefinition = "json")
    private VenueAppearance appearance;

    public VenueAppearance effectiveAppearance() {
        return appearance == null ? getLayout().getAppearance() : appearance;
    }

    /** Activated only by a verified ticket import. Never set by the event edit form. */
    @Column(name = "external_seat_tickets", nullable = false)
    private boolean externalSeatTickets;

    @OneToMany(mappedBy = "event", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<EventPricing> pricing = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "event_table_override", joinColumns = @JoinColumn(name = "event_id"))
    private List<EventTableOverride> tableOverrides = new ArrayList<>();

    public void addPricing(EventPricing p) {
        p.setEvent(this);
        this.pricing.add(p);
    }

    public void clearPricing() {
        this.pricing.clear();
    }
}
