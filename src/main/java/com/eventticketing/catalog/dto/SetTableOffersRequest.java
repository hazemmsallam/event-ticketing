package com.eventticketing.catalog.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;

public record SetTableOffersRequest(@NotNull List<@Valid @NotNull Item> tables) {
    public record Item(@NotNull Long tableId, @NotNull String sellingMode, @NotNull String ticketMode,
                       @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal price) {}
}
