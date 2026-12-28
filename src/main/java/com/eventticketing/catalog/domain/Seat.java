package com.eventticketing.catalog.domain;

import com.eventticketing.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "seat", uniqueConstraints = {
        @UniqueConstraint(name = "uq_seat_layout_label", columnNames = {"layout_id", "label"})
})
@Getter
@Setter
@NoArgsConstructor
public class Seat extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layout_id", nullable = false)
    private HallLayout layout;

    /** Alphabetical row prefix, e.g. "A", "B", ... "AA". */
    @Column(name = "row_label", nullable = false, length = 8)
    private String rowLabel;

    /** 1-based row position, used for ordering. */
    @Column(name = "row_index", nullable = false)
    private int rowIndex;

    /** 1-based seat number within the row. */
    @Column(name = "seat_number", nullable = false)
    private int seatNumber;

    /** Optional physical block and order within this row. Null means infer from geometry. */
    @Column(name = "assignment_block")
    private Integer assignmentBlock;

    @Column(name = "assignment_position")
    private Integer assignmentPosition;

    /** Full seat label, e.g. "A1". Unique within a hall. */
    @Column(name = "label", nullable = false, length = 16)
    private String label;

    /**
     * The section this seat belongs to. Draft hall layouts may temporarily leave this null, but a
     * seated event cannot be published until every seat belongs to a seated section.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "section_id", nullable = false)
    private Section section;

    /** Optional explicit membership in a table in this layout and section. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "table_id")
    private VenueTable table;

    public String getTableKey() {
        return table == null ? null : table.getTableKey();
    }

    public LayoutSurface getSurface() {
        return section == null ? null : section.getSurface();
    }

    public String getStandKey() {
        return section == null ? null : section.surfaceKey();
    }

    @Column(name = "layout_x")
    private Integer layoutX;

    @Column(name = "layout_y")
    private Integer layoutY;

    @Column(name = "rotation_degrees")
    private Integer rotationDegrees;

    @Column(name = "layout_width")
    private Integer layoutWidth;

    @Column(name = "layout_height")
    private Integer layoutHeight;

    /** Unassigned seats in a draft may have a free-text label before a section exists. */
    @Column(name = "draft_section_name", length = 80)
    private String draftSectionName;

    public void setSection(Section section) {
        this.section = section;
        if (section != null) draftSectionName = null;
    }
}
