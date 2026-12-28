package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.LayoutObject;
import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.SeatNumberingScheme;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.eventticketing.catalog.domain.TableShape;
import com.eventticketing.catalog.domain.VenueTable;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.common.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HallLayoutClonerTest {
    @Test
    void rebuildsTableAndChairLinksEvenWhenSectionNamesMatch() {
        HallLayout hall = new HallLayout();
        hall.setId(9L);
        hall.setVersion(3L);
        hall.setSeated(true);
        hall.setNumberingScheme(SeatNumberingScheme.ALPHA_ROW_NUMERIC_SEAT);
        hall.setCapacity(7);
        hall.setLayoutWidth(1200);
        hall.setLayoutHeight(800);
        hall.setVenueStyle("GOLD-GOLD");
        hall.setImageUrls(List.of("/uploads/hall.jpg"));
        hall.setVideoRef(new HallLayout.VideoRef(HallLayout.VideoRef.Type.YOUTUBE, "example"));
        Section left = addSection(hall, 11L);
        Section right = addSection(hall, 12L);
        VenueTable chairless = addTable(hall, left, 21L, 6, "PER_TABLE");
        VenueTable table = addTable(hall, right, 22L, 1, "PER_SEAT");
        Seat chair = new Seat();
        chair.setId(31L);
        chair.setSection(right);
        chair.setTable(table);
        chair.setRowLabel("B");
        chair.setRowIndex(2);
        chair.setSeatNumber(5);
        chair.setLabel("B1-5");
        chair.setAssignmentBlock(3);
        chair.setAssignmentPosition(1);
        chair.setLayoutX(80);
        chair.setLayoutY(125);
        chair.setLayoutWidth(15);
        chair.setLayoutHeight(16);
        chair.setRotationDegrees(90);
        hall.addSeat(chair);

        HallLayout clone = HallLayoutCloner.copyOf(hall);
        assertThat(clone.getId()).isNull();
        assertThat(clone.getVersion()).isNull();
        assertThat(clone.isSeated()).isTrue();
        assertThat(clone.getCapacity()).isEqualTo(7);
        assertThat(clone.getLayoutWidth()).isEqualTo(1200);
        assertThat(clone.getLayoutHeight()).isEqualTo(800);
        assertThat(clone.surface("@floor").getPoints()).isEqualTo(hall.surface("@floor").getPoints());
        assertThat(clone.surface("@floor").getPoints().get(2)).isEqualTo(new PointItem(1200, 800));
        clone.resizeCanvas(1400, 820);
        assertThat(clone.surface("@floor").getPoints().get(2)).isEqualTo(new PointItem(1400, 820));
        assertThat(hall.surface("@floor").getPoints().get(2)).isEqualTo(new PointItem(1200, 800));
        assertThat(clone.getVenueStyle()).isEqualTo("GOLD-GOLD");
        assertThat(clone.getNumberingScheme()).isEqualTo(hall.getNumberingScheme());
        assertThat(clone.getImageUrls()).isEmpty();
        assertThat(clone.getVideoRef()).isNull();
        assertThat(clone.getSections()).hasSize(2).allSatisfy(s -> {
            assertThat(s.getLayout()).isSameAs(clone);
            assertThat(s.getId()).isNull();
        });
        assertThat(clone.getLayoutObjects()).isEmpty();
        assertThat(clone.getTables()).hasSize(2).allSatisfy(t -> {
            assertThat(t.getLayout()).isSameAs(clone);
            assertThat(t.getSurface()).isSameAs(clone.surface("@floor"));
            assertThat(t.getId()).isNull();
        });
        assertThat(clone.getTables().getFirst().getSection()).isSameAs(clone.getSections().getFirst());
        assertThat(clone.getTables().getLast().getSection()).isSameAs(clone.getSections().getLast());
        for (int i = 0; i < 2; i++) {
            assertThat(clone.getTables().get(i)).usingRecursiveComparison()
                    .ignoringFields("id", "layout", "section", "surface").isEqualTo(hall.getTables().get(i));
        }
        Seat seat = clone.getSeats().getFirst();
        assertThat(seat.getLayout()).isSameAs(clone);
        assertThat(seat.getId()).isNull();
        assertThat(seat.getSection()).isSameAs(clone.getSections().getLast());
        assertThat(seat.getTable()).isSameAs(clone.getTables().getLast()).isNotSameAs(table);
        assertThat(seat).usingRecursiveComparison().ignoringFields("id", "layout", "section", "table").isEqualTo(chair);
        var tables = HallTables.snapshot(clone);
        assertThat(tables.get(table.getTableKey()).chairs()).containsExactly(seat);
        assertThat(tables.get(chairless.getTableKey()).chairs()).isEmpty();
        seat.setLabel("NEW");
        clone.getTables().getLast().setTicketMode("PER_TABLE");
        assertThat(chair.getLabel()).isEqualTo("B1-5");
        assertThat(table.getTicketMode()).isEqualTo("PER_SEAT");
    }

    @Test
    void cloningSharedStandPreservesPhysicalKeysButRebuildsEachFareReference() {
        HallLayout hall = new HallLayout();
        var points = new ArrayList<>(List.of(new PointItem(0, 0), new PointItem(240, 0),
                new PointItem(240, 100), new PointItem(0, 100)));
        var heights = new HashMap<>(Map.of("1", 6));
        var stand = new StandItem("balcony", "Balcony", points,
                new SectionTiering("TIERED", "INDOOR", 0, 8, 6, heights));
        var stands = new ArrayList<>(List.of(stand));
        hall.setStands(stands);
        for (int i = 0; i < 2; i++) {
            Seat seat = new Seat();
            seat.setId(30L + i);
            seat.setSection(addSection(hall, 10L + i));
            seat.getSection().setSurface(hall.surface(stand.key()));
            hall.addSeat(seat);
        }

        HallLayout clone = HallLayoutCloner.copyOf(hall);
        assertThat(clone.getStands()).containsExactly(stand);
        assertThat(clone.getSeats()).hasSize(2);
        for (int i = 0; i < 2; i++) {
            Seat copy = clone.getSeats().get(i);
            assertThat(copy.getId()).isNull();
            assertThat(copy.getSection()).isSameAs(clone.getSections().get(i));
            assertThat(copy.getStandKey()).isEqualTo("balcony");
            assertThat(copy.getSurface()).isSameAs(clone.surface("balcony")).isNotSameAs(hall.surface("balcony"));
        }
        stands.clear();
        points.clear();
        heights.put("1", 22);
        assertThat(clone.getStands().getFirst().points()).hasSize(4);
        assertThat(clone.getStands().getFirst().tiering().heights()).containsEntry("1", 6);
    }

    @Test
    void isolatesStagePolygonsAndGeneralAdmissionTerraceHeights() {
        HallLayout hall = new HallLayout();
        List<PointItem> outline = List.of(new PointItem(10, 30), new PointItem(30, 30), new PointItem(10, 10));
        hall.setStagePoints(outline);
        Section terrace = addSection(hall, 3L);
        terrace.setBookingMode(SectionBookingMode.GENERAL_ADMISSION);
        terrace.setCapacity(180);
        terrace.setShapeKind(SectionShape.CURVE);
        terrace.setPoints(outline);
        terrace.setColor("#432465");
        terrace.setServiceFeePerTicket(new BigDecimal("1.25"));
        terrace.setTiering(new SectionTiering("TERRACE", "INDOOR", 0, 6, 20, Map.of("1", 20, "2", 26)));

        HallLayout clone = HallLayoutCloner.copyOf(hall);
        Section section = clone.getSections().getFirst();
        assertThat(section).usingRecursiveComparison().ignoringFields("id", "layout", "surface.layout").isEqualTo(terrace);
        assertThat(section.getSurface().getLayout()).isSameAs(clone);
        assertThat(section.getSurface()).isNotSameAs(terrace.getSurface());
        assertThat(clone.getStagePoints()).isEqualTo(outline);
        clone.getStagePoints().clear();
        section.getPoints().clear();
        section.getTiering().heights().put("2", 35);
        assertThat(hall.getStagePoints()).hasSize(3);
        assertThat(terrace.getPoints()).hasSize(3);
        assertThat(terrace.getTiering().heights()).containsEntry("2", 26);
    }

    @Test
    void acceptsAnEmptyPlanAndPreservesUnassignedDraftItems() {
        HallLayout hall = new HallLayout();
        assertThat(HallLayoutCloner.copyOf(hall).getSections()).isEmpty();
        LayoutObject gate = new LayoutObject();
        gate.setObjectType(LayoutObjectType.GATE);
        hall.addLayoutObject(gate);
        hall.addSeat(new Seat());
        HallLayout clone = HallLayoutCloner.copyOf(hall);
        assertThat(clone.getStagePoints()).isNull();
        assertThat(clone.getSeats().getFirst().getSection()).isNull();
        assertThat(clone.getLayoutObjects().getFirst().getObjectType()).isEqualTo(LayoutObjectType.GATE);
        assertThat(clone.getTables()).isEmpty();
    }

    @Test
    void rejectsForeignSectionsInsteadOfSilentlyDroppingTheirLinks() {
        HallLayout hall = new HallLayout();
        addSection(hall, 1L);
        Seat seat = new Seat();
        seat.setSection(addSection(new HallLayout(), 2L));
        hall.addSeat(seat);
        assertThatThrownBy(() -> HallLayoutCloner.copyOf(hall)).isInstanceOf(BusinessRuleException.class);
    }

    private Section addSection(HallLayout hall, long id) {
        Section section = new Section();
        section.setId(id);
        section.setName("VIP");
        section.setBookingMode(SectionBookingMode.SEATED);
        section.setSurface(hall.gridFloor());
        hall.addSection(section);
        return section;
    }

    private VenueTable addTable(HallLayout hall, Section section, long id, int capacity, String ticketMode) {
        VenueTable table = new VenueTable();
        table.setId(id);
        table.setSection(section);
        table.setShape(TableShape.RECTANGLE);
        table.setLabel("1");
        table.setTableKey("table-" + id);
        table.setSellingMode("WHOLE_TABLE");
        table.setTicketMode(ticketMode);
        table.setGuestCapacity(capacity);
        table.setLayoutX(45);
        table.setLayoutY(70);
        table.setLayoutZ(5);
        table.setLayoutWidth(120);
        table.setLayoutDepth(50);
        table.setObjectHeight(30);
        table.setRotationDegrees(35);
        hall.addTable(table);
        return table;
    }
}
