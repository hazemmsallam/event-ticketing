package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Hall;
import com.eventticketing.catalog.domain.LayoutObject;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.common.exception.BusinessRuleException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Copies the editable plan only. Media belongs to the venue and inventory belongs to the event. */
final class HallLayoutCloner {
    private HallLayoutCloner() {}

    static Hall copyOf(Hall source) {
        Hall copy = new Hall();
        copy.setName(source.getName());
        copy.setAddress(source.getAddress());
        copy.setCapacity(source.getCapacity());
        copy.setSeated(source.isSeated());
        copy.setNumberingScheme(source.getNumberingScheme());
        copy.setLayoutWidth(source.getLayoutWidth());
        copy.setLayoutHeight(source.getLayoutHeight());
        copy.setVenueStyle(source.getVenueStyle());
        copy.setAppearance(source.getAppearance());
        if (!source.getStands().isEmpty()) {
            copy.setStands(source.getStands().stream().map(stand -> new StandItem(
                    stand.key(), stand.name(), new ArrayList<>(stand.points()), copyTiering(stand.tiering()))).toList());
        }
        if (source.getStagePoints() != null) copy.setStagePoints(new ArrayList<>(source.getStagePoints()));

        // Multiple sections can have the same name. Resolve even lazy references by their original ID.
        Map<Long, Section> sections = new HashMap<>();
        for (Section original : source.getSections()) {
            Section section = copySection(original);
            copy.addSection(section);
            if (sections.put(original.getId(), section) != null) {
                throw new BusinessRuleException("Cannot clone a layout with duplicate section IDs.");
            }
        }
        for (LayoutObject original : source.getLayoutObjects()) {
            copy.addLayoutObject(copyObject(original, resolve(sections, original.getSection())));
        }
        for (Seat original : source.getSeats()) {
            copy.addSeat(copySeat(original, resolve(sections, original.getSection())));
        }
        return copy;
    }

    private static Section resolve(Map<Long, Section> sections, Section original) {
        if (original == null) return null;
        Section section = sections.get(original.getId());
        if (section == null) {
            throw new BusinessRuleException("Cannot clone a layout with a reference to another layout's section.");
        }
        return section;
    }

    private static Section copySection(Section source) {
        Section copy = new Section();
        copy.setName(source.getName());
        copy.setBookingMode(source.getBookingMode());
        copy.setCapacity(source.getCapacity());
        copy.setServiceFeePerTicket(source.getServiceFeePerTicket());
        copy.setShapeKind(source.getShapeKind());
        copy.setPoints(new ArrayList<>(source.getPoints()));
        copy.setColor(source.getColor());
        copy.setTiering(copyTiering(source.getTiering()));
        return copy;
    }

    private static SectionTiering copyTiering(SectionTiering tiering) {
        return tiering == null ? null : new SectionTiering(tiering.mode(), tiering.setting(), tiering.angle(),
                tiering.rise(), tiering.base(), tiering.heights() == null ? null : new LinkedHashMap<>(tiering.heights()));
    }

    private static LayoutObject copyObject(LayoutObject source, Section section) {
        LayoutObject copy = new LayoutObject();
        copy.setObjectType(source.getObjectType());
        copy.setShape(source.getShape());
        copy.setLabel(source.getLabel());
        // Table keys are scoped to one layout. Preserve the key on both the table and its chairs.
        copy.setTableKey(source.getTableKey());
        copy.setSection(section);
        copy.setGuestCapacity(source.getGuestCapacity());
        copy.setSellingMode(source.getSellingMode());
        copy.setTicketMode(source.getTicketMode());
        copy.setLayoutX(source.getLayoutX());
        copy.setLayoutY(source.getLayoutY());
        copy.setLayoutZ(source.getLayoutZ());
        copy.setRotationDegrees(source.getRotationDegrees());
        copy.setLayoutWidth(source.getLayoutWidth());
        copy.setLayoutDepth(source.getLayoutDepth());
        copy.setObjectHeight(source.getObjectHeight());
        return copy;
    }

    private static Seat copySeat(Seat source, Section section) {
        Seat copy = new Seat();
        copy.setRowLabel(source.getRowLabel());
        copy.setRowIndex(source.getRowIndex());
        copy.setSeatNumber(source.getSeatNumber());
        copy.setAssignmentBlock(source.getAssignmentBlock());
        copy.setAssignmentPosition(source.getAssignmentPosition());
        copy.setLabel(source.getLabel());
        copy.setSection(section);
        copy.setSectionName(source.getSectionName());
        copy.setStandKey(source.getStandKey());
        copy.setTableKey(source.getTableKey());
        copy.setLayoutX(source.getLayoutX());
        copy.setLayoutY(source.getLayoutY());
        copy.setRotationDegrees(source.getRotationDegrees());
        copy.setLayoutWidth(source.getLayoutWidth());
        copy.setLayoutHeight(source.getLayoutHeight());
        return copy;
    }
}
