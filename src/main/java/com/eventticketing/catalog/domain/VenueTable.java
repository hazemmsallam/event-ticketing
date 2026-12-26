package com.eventticketing.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/** A table on one layout. A drawing without a table key stays outside ticket inventory. */
@Entity
@Table(name = "venue_table", uniqueConstraints = @UniqueConstraint(
        name = "uq_venue_table_key", columnNames = {"layout_id", "table_key"}))
@Getter
@Setter
public class VenueTable extends LayoutElement {

    @Override
    public LayoutObjectType getObjectType() {
        return LayoutObjectType.TABLE;
    }

    public LayoutSurface getSurface() {
        return section == null ? null : section.getSurface();
    }

    /** Stable editor key within one layout, including before a new table has an ID. */
    @Column(name = "table_key", length = 64)
    private String tableKey;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "section_id", nullable = false)
    private Section section;

    /** Number of assigned chairs, or a declared guest capacity for a chairless table. */
    @Column(name = "guest_capacity")
    private Integer guestCapacity;

    @Column(name = "selling_mode", length = 24)
    private String sellingMode;

    @Column(name = "ticket_mode", length = 24)
    private String ticketMode;
}
