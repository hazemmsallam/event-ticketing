package com.eventticketing.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** A non-bookable screen, entrance or gate on the plan. Tables use {@link VenueTable}. */
@Entity
@Table(name = "layout_object")
@Getter
@Setter
public class LayoutObject extends LayoutElement {

    @Enumerated(EnumType.STRING)
    @Column(name = "object_type", nullable = false, length = 24)
    private LayoutObjectType objectType;
}
