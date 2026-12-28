package com.eventticketing.catalog.domain;

import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.common.domain.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/** A physical part of one layout. Its key survives moves, renames and changes of use. */
@Entity
@Table(name = "layout_surface")
@Getter
public class LayoutSurface extends BaseEntity {
    // Reserved outside the alphabet accepted from the editor. The floor follows the canvas.
    public static final String FLOOR = "@floor";

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layout_id", nullable = false)
    private HallLayout layout;

    @Column(name = "surface_key", nullable = false, length = 64)
    private String key;
    @Column(nullable = false)
    private String name;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "surface_type", length = 24, nullable = false)
    private SurfaceType type;
    private Integer steps;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json", nullable = false)
    private List<PointItem> points;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json")
    private SectionTiering tiering;

    protected LayoutSurface() {}

    LayoutSurface(HallLayout hall, String key) {
        this.layout = hall;
        this.key = key;
    }

    static LayoutSurface floor(HallLayout hall, int width, int height) {
        LayoutSurface floor = new LayoutSurface(hall, FLOOR);
        floor.name = "Floor";
        floor.type = SurfaceType.FLAT;
        floor.steps = 0;
        floor.setFloorBounds(width, height);
        return floor;
    }

    void setFloorBounds(int width, int height) {
        if (!FLOOR.equals(key)) throw new IllegalStateException("Only the floor follows the canvas.");
        points = List.of(new PointItem(0, 0), new PointItem(width, 0),
                new PointItem(width, height), new PointItem(0, height));
    }

    void update(StandItem item) {
        name = item.name();
        type = item.type();
        steps = item.steps();
        points = item.points();
        tiering = item.tiering();
    }

    public StandItem asStand() {
        return new StandItem(key, name, points, tiering, type, steps);
    }
}
