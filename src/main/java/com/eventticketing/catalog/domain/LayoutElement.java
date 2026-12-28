package com.eventticketing.catalog.domain;

import com.eventticketing.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;
import lombok.Setter;

/** Shared geometry for a table or a decoration, in the same coordinate space as the seats. */
@MappedSuperclass
@Getter
@Setter
public abstract class LayoutElement extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layout_id", nullable = false)
    private HallLayout layout;

    public abstract LayoutObjectType getObjectType();

    @Enumerated(EnumType.STRING)
    @Column(name = "shape", length = 16)
    private TableShape shape;

    @Column(name = "label", length = 80)
    private String label;

    @Column(name = "layout_x")
    private Integer layoutX;

    @Column(name = "layout_y")
    private Integer layoutY;

    /** Vertical offset above the floor. */
    @Column(name = "layout_z")
    private Integer layoutZ;

    @Column(name = "rotation_degrees")
    private Integer rotationDegrees;

    @Column(name = "layout_width")
    private Integer layoutWidth;

    @Column(name = "layout_depth")
    private Integer layoutDepth;

    @Column(name = "object_height")
    private Integer objectHeight;
}
