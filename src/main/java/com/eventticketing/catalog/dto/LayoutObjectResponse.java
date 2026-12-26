package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.LayoutElement;
import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.TableShape;
import com.eventticketing.catalog.domain.VenueTable;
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

    public static LayoutObjectResponse from(LayoutElement o) {
        if (o instanceof VenueTable table) {
            return new LayoutObjectResponse(table.getId(), table.getObjectType(), table.getShape(), table.getLabel(),
                    table.getLayoutX(), table.getLayoutY(), table.getLayoutZ(), table.getRotationDegrees(),
                    table.getLayoutWidth(), table.getLayoutDepth(), table.getObjectHeight(), table.getTableKey(),
                    table.getSection() == null ? null : table.getSection().getId(), table.getGuestCapacity(),
                    table.getSellingMode(), table.getTicketMode());
        }
        return new LayoutObjectResponse(o.getId(), o.getObjectType(), o.getShape(), o.getLabel(),
                o.getLayoutX(), o.getLayoutY(), o.getLayoutZ(), o.getRotationDegrees(),
                o.getLayoutWidth(), o.getLayoutDepth(), o.getObjectHeight());
    }
}
