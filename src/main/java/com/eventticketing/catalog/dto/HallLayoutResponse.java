package com.eventticketing.catalog.dto;

/** id is the editable layout. hallId is the venue shared by all its layouts. */
public record HallLayoutResponse(Long id, Long hallId, String name, boolean defaultLayout,
                                 int capacity, long seatCount, long tableCount, boolean inUse) {}
