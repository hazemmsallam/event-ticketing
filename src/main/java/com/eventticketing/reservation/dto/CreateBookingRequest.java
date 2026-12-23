package com.eventticketing.reservation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/** Explicit seats or automatic quantities per seated section, optionally with tables and GA tickets.
 * The combined limit is checked against the locked event before allocating seats. */
public record CreateBookingRequest(
        @NotNull Long eventId,
        List<Long> seatIds,
        List<@Valid @NotNull GeneralAdmissionSelection> generalAdmission,
        List<@Valid @NotNull SeatedSection> seatedSections,
        List<@NotNull Long> tableIds
) {
    public CreateBookingRequest(Long eventId, List<Long> seatIds, List<GeneralAdmissionSelection> generalAdmission,
                                List<SeatedSection> seatedSections) {
        this(eventId, seatIds, generalAdmission, seatedSections, null);
    }

    public record SeatedSection(@NotNull Long sectionId, @NotNull @Min(1) Integer quantity) {}

    public CreateBookingRequest(Long eventId, List<Long> seatIds, List<GeneralAdmissionSelection> generalAdmission) {
        this(eventId, seatIds, generalAdmission, null);
    }
}
