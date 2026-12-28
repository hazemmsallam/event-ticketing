package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.LayoutElement;
import com.eventticketing.catalog.domain.LayoutObject;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.VenueTable;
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

    static HallLayout copyOf(HallLayout source) {
        HallLayout copy = new HallLayout();
        copy.setName(source.getName());
        copy.setAddress(source.getAddress());
        copy.setCapacity(source.getCapacity());
        copy.setSeated(source.isSeated());
        copy.setNumberingScheme(source.getNumberingScheme());
        copy.resizeCanvas(source.getLayoutWidth(), source.getLayoutHeight());
        copy.setVenueStyle(source.getVenueStyle());
        copy.setArchitectureTemplate(source.getArchitectureTemplate());
        copy.setAppearance(source.getAppearance());
        copy.setStadiumMedia(source.getStadiumMedia());
        copy.setStadiumDesign(source.getStadiumDesign());
        copy.setHallDesign(source.getHallDesign());
        if (!source.getStands().isEmpty()) {
            copy.setStands(source.getStands().stream().map(stand -> new StandItem(
                    stand.key(), stand.name(), new ArrayList<>(stand.points()), copyTiering(stand.tiering()),
                    stand.type(), stand.steps())).toList());
        }
        if (source.getStagePoints() != null) copy.setStagePoints(new ArrayList<>(source.getStagePoints()));

        // Multiple sections can have the same name. Resolve even lazy references by their original ID.
        Map<Long, Section> sections = new HashMap<>();
        for (Section original : source.getSections()) {
            Section section = copySection(original);
            section.setSurface(original.surfaceKey() == null ? copy.gridFloor() : copy.surface(original.surfaceKey()));
            copy.addSection(section);
            if (sections.put(original.getId(), section) != null) {
                throw new BusinessRuleException("Cannot clone a layout with duplicate section IDs.");
            }
        }
        for (LayoutObject original : source.getLayoutObjects()) {
            LayoutObject object = new LayoutObject();
            object.setObjectType(original.getObjectType());
            copyGeometry(original, object);
            copy.addLayoutObject(object);
        }
        Map<Long, VenueTable> tables = new HashMap<>();
        for (VenueTable original : source.getTables()) {
            VenueTable table = new VenueTable();
            copyGeometry(original, table);
            table.setTableKey(original.getTableKey());
            table.setSection(resolve(sections, original.getSection()));
            table.setGuestCapacity(original.getGuestCapacity());
            table.setSellingMode(original.getSellingMode());
            table.setTicketMode(original.getTicketMode());
            copy.addTable(table);
            if (tables.put(original.getId(), table) != null) {
                throw new BusinessRuleException("Cannot clone a layout with duplicate table IDs.");
            }
        }
        for (Seat original : source.getSeats()) {
            Seat seat = copySeat(original, resolve(sections, original.getSection()));
            if (original.getTable() != null) {
                VenueTable table = tables.get(original.getTable().getId());
                if (table == null) {
                    throw new BusinessRuleException("Cannot clone a layout with a reference to another layout's table.");
                }
                seat.setTable(table);
            }
            copy.addSeat(seat);
        }
        copy.reconcileFloor();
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
                tiering.rise(), tiering.base(), tiering.heights() == null ? null : new LinkedHashMap<>(tiering.heights()),
                tiering.structure());
    }

    private static void copyGeometry(LayoutElement source, LayoutElement copy) {
        copy.setShape(source.getShape());
        copy.setLabel(source.getLabel());
        copy.setLayoutX(source.getLayoutX());
        copy.setLayoutY(source.getLayoutY());
        copy.setLayoutZ(source.getLayoutZ());
        copy.setRotationDegrees(source.getRotationDegrees());
        copy.setLayoutWidth(source.getLayoutWidth());
        copy.setLayoutDepth(source.getLayoutDepth());
        copy.setObjectHeight(source.getObjectHeight());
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
        if (section == null) copy.setDraftSectionName(source.getDraftSectionName());
        copy.setLayoutX(source.getLayoutX());
        copy.setLayoutY(source.getLayoutY());
        copy.setRotationDegrees(source.getRotationDegrees());
        copy.setLayoutWidth(source.getLayoutWidth());
        copy.setLayoutHeight(source.getLayoutHeight());
        return copy;
    }
}
