package com.eventticketing.reservation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Replace a pending selection. Omitted seats and GA are cleared. To remove all tables,
 * send an explicit empty tableIds array. A legacy edit cannot silently release a table.
 */
public record ChangeBookingItemsRequest(
        List<Long> seatIds,
        List<@Valid @NotNull GeneralAdmissionSelection> generalAdmission,
        List<@NotNull Long> tableIds
) {
}
