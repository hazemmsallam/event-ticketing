package com.eventticketing.reservation.dto;

import com.eventticketing.catalog.dto.TableOffer;
import com.eventticketing.reservation.domain.SeatAvailabilityStatus;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

public record TableAvailability(@JsonUnwrapped TableOffer offer,
                                SeatAvailabilityStatus status, boolean ticketMissing) {}
