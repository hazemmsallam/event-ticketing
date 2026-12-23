package com.eventticketing.catalog.domain;

import com.eventticketing.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A physical object on the hall's plan. An explicit table key opts a TABLE into inventory.
 * Existing table drawings and all other objects stay decorative. Prices belong to events.
 *
 * <p>Position and footprint share the seat coordinate space so the same 2D/3D editor can arrange
 * both: {@code layoutX}/{@code layoutY} is the top-down position and {@code layoutWidth}/
 * {@code layoutDepth} the footprint. {@code layoutZ} (vertical offset off the floor) and
 * {@code objectHeight} (physical height) add the extra dimensions a flat seat does not need.
 */
@Entity
@Table(name = "layout_object", uniqueConstraints = @UniqueConstraint(
        name = "uq_layout_table_key", columnNames = {"hall_id", "table_key"}))
@Getter
@Setter
@NoArgsConstructor
public class LayoutObject extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hall_id", nullable = false)
    private Hall hall;

    @Enumerated(EnumType.STRING)
    @Column(name = "object_type", nullable = false, length = 24)
    private LayoutObjectType objectType;

    /** Footprint shape. Screens use a rectangular footprint. */
    @Enumerated(EnumType.STRING)
    @Column(name = "shape", length = 16)
    private TableShape shape;

    /** Optional free-text name/label shown in the editor and customer view. */
    @Column(name = "label", length = 80)
    private String label;

    /** Stable within a hall, including before a new chair or table has a database ID. */
    @Column(name = "table_key", length = 64)
    private String tableKey;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "section_id")
    private Section section;

    /** Count of assigned chairs, or a declared guest capacity for a chairless table. */
    @Column(name = "guest_capacity")
    private Integer guestCapacity;

    @Column(name = "selling_mode", length = 24)
    private String sellingMode;

    @Column(name = "ticket_mode", length = 24)
    private String ticketMode;

    /** Top-down position, in the same pixel space as {@link Seat#getLayoutX()}. */
    @Column(name = "layout_x")
    private Integer layoutX;

    @Column(name = "layout_y")
    private Integer layoutY;

    /** Vertical position (elevation off the floor); usually 0 for a table standing on the ground. */
    @Column(name = "layout_z")
    private Integer layoutZ;

    @Column(name = "rotation_degrees")
    private Integer rotationDegrees;

    /** Footprint width (X). For a circle this is the diameter. */
    @Column(name = "layout_width")
    private Integer layoutWidth;

    /** Footprint depth/length (Y). For screens this is the panel thickness in the plan view. */
    @Column(name = "layout_depth")
    private Integer layoutDepth;

    /** Physical vertical height. For screens this is the display-panel height. */
    @Column(name = "object_height")
    private Integer objectHeight;
}
