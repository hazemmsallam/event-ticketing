package com.eventticketing.reservation.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * Replaces the seats held by a pending booking. The resulting number of seats must still be
 * within the event's ticket limit.
 */
public record ChangeSeatsRequest(
        @NotEmpty List<Long> seatIds
) {
}
