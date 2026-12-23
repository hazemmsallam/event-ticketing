package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.LayoutObject;
import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.TableShape;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Layout geometry plus optional sales defaults. Event pricing and inventory are separate.
 */
public record LayoutObjectResponse(
        Long id,
        LayoutObjectType objectType,
        TableShape shape,
        String label,
        Integer layoutX,
        Integer layoutY,
        Integer layoutZ,
        Integer rotationDegrees,
        Integer layoutWidth,
        Integer layoutDepth,
        Integer objectHeight,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tableKey,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long sectionId,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer guestCapacity,
        @JsonInclude(JsonInclude.Include.NON_NULL) String sellingMode,
        @JsonInclude(JsonInclude.Include.NON_NULL) String ticketMode
) implements SeatMapObject {
    public LayoutObjectResponse(Long id, LayoutObjectType objectType, TableShape shape, String label,
                                Integer layoutX, Integer layoutY, Integer layoutZ, Integer rotationDegrees,
                                Integer layoutWidth, Integer layoutDepth, Integer objectHeight) {
        this(id, objectType, shape, label, layoutX, layoutY, layoutZ, rotationDegrees, layoutWidth,
                layoutDepth, objectHeight, null, null, null, null, null);
    }

    public static LayoutObjectResponse from(LayoutObject o) {
        return new LayoutObjectResponse(o.getId(), o.getObjectType(), o.getShape(), o.getLabel(),
                o.getLayoutX(), o.getLayoutY(), o.getLayoutZ(), o.getRotationDegrees(),
                o.getLayoutWidth(), o.getLayoutDepth(), o.getObjectHeight(), o.getTableKey(),
                o.getSection() == null ? null : o.getSection().getId(), o.getGuestCapacity(),
                o.getSellingMode(), o.getTicketMode());
    }
}
