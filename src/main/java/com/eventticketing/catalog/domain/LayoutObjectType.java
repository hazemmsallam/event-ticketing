package com.eventticketing.catalog.domain;

/**
 * Kind of object placed in a hall's 3D layout.
 */
public enum LayoutObjectType {
    /** A table drawing, optionally configured with explicit membership and sales defaults. */
    TABLE,
    /** A TV, projection screen or display panel: visualisation only and never bookable. */
    SCREEN,
    /** Directional marker for a venue entrance. */
    ENTRANCE,
    /** Labelled access gate within or around the venue. */
    GATE,
    /** Straight and U-shaped floor markings along the entrance boundary. */
    GATE_LINE,
    GATE_RECESS
}
