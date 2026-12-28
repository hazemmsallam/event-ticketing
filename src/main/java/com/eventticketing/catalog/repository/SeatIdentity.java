package com.eventticketing.catalog.repository;

/** Narrow projection for price and availability requests. */
public record SeatIdentity(Long seatId, Long sectionId) {}
