package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.*;
import com.eventticketing.catalog.repository.*;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.reservation.domain.SeatTicketStock;
import com.eventticketing.reservation.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.*;

import static com.eventticketing.reservation.service.TicketWorkbookTest.workbook;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TicketInventoryServiceTest {
    final EventRepository events = mock(EventRepository.class);
    final HallLayoutRepository halls = mock(HallLayoutRepository.class);
    final SeatRepository seats = mock(SeatRepository.class);
    final BookingRepository bookings = mock(BookingRepository.class);
    final SeatTicketStockRepository stock = mock(SeatTicketStockRepository.class);
    final TicketRepository issued = mock(TicketRepository.class);
    final TicketInventoryService service = new TicketInventoryService(events, halls, seats, bookings, stock, issued, Clock.systemUTC());
    final Event event = new Event();
    final HallLayout hall = new HallLayout();

    @BeforeEach
    void setUp() {
        hall.setId(3L);
        event.setId(2L);
        event.setLayout(hall);
        for (int i = 1; i <= 2; i++) {
            Section section = new Section();
            section.setId(10L + i);
            section.setName("VIP");
            section.setBookingMode(SectionBookingMode.SEATED);
            Seat seat = new Seat();
            seat.setId((long) i);
            seat.setSection(section);
            seat.setLabel(i == 1 ? "B9-1" : "D9-1");
            hall.addSeat(seat);
        }
        when(events.findById(2L)).thenReturn(Optional.of(event));
        when(events.findByIdForUpdate(2L)).thenReturn(Optional.of(event));
        when(halls.findByIdForUpdate(3L)).thenReturn(Optional.of(hall));
        when(seats.findByLayoutIdOrderByRowIndexAscSeatNumberAsc(3L)).thenReturn(hall.getSeats());
    }

    @Test
    void onlyExactLabelsMapToSeatIdsIndependentOfSectionNamesAndFileOrder() throws Exception {
        byte[] file = workbook(new String[]{"D9-1","0002","CODE2"}, new String[]{"B9-1","0001"});
        var review = service.preview(2L,file);
        assertThat(review.rows()).extracting(TicketInventoryService.Match::sectionId).containsExactly(12L,11L);
        assertThat(review.matched()).isEqualTo(2);
        assertThat(review.previewToken()).isNotBlank();
        assertThat(event.isExternalSeatTickets()).isFalse();
        verify(stock,never()).saveAllAndFlush(any());
        assertThatThrownBy(() -> service.confirm(2L,file,review.previewToken(),false))
                .isInstanceOf(BusinessRuleException.class);
        service.confirm(2L,file,review.previewToken(),true);
        assertThat(event.isExternalSeatTickets()).isTrue();
        verify(stock).saveAllAndFlush(argThat(items -> {
            assertThat(items).extracting(SeatTicketStock::getSeatId, SeatTicketStock::getTicketNumber, SeatTicketStock::getBarcode)
                    .containsExactly(tuple(2L,"0002","CODE2"),tuple(1L,"0001","0001"));
            return true;
        }));
    }

    @Test
    void rejectsMixedBadRowsAsOneBatchAndReportsMissingSeats() throws Exception {
        for (String[] bad : List.of(new String[]{"d9-1","002"}, new String[]{"B9-1","002"},
                new String[]{"D9-1","001"}, new String[]{"D9-1","002","001"},
                new String[]{"D9-1","TKT-450-001"}, new String[]{"D9-1","x".repeat(49)},
                new String[]{"D9-1"," 002"}, new String[]{"D9-1","002","رمز"})) {
            byte[] file = workbook(new String[]{"B9-1","001"}, bad);
            var review = service.preview(2L,file);
            assertThat(review.rows().getLast().error()).isNotBlank();
            assertThat(review.missingLabels()).contains("D9-1");
            assertThat(review.previewToken()).isNull();
            assertThatThrownBy(() -> service.confirm(2L,file,"wrong",true)).isInstanceOf(ConflictException.class);
        }
        verify(stock,never()).saveAllAndFlush(any());
    }

    @Test
    void wholeTablePassReplacesItsChairLabelAndSharesTheSameInventory() throws Exception {
        Seat member = hall.getSeats().getFirst();
        VenueTable table = new VenueTable();
        table.setId(51L);
        table.setTableKey("banquet-9");
        member.setTable(table);
        table.setLabel("9");
        table.setSection(member.getSection());
        table.setSellingMode("WHOLE_TABLE");
        table.setTicketMode("PER_TABLE");
        hall.addTable(table);

        var invalid = service.preview(2L, workbook(new String[]{"B9-1","EXT-1"}));
        assertThat(invalid.previewToken()).isNull();
        assertThat(invalid.missingLabels()).containsExactlyInAnyOrder("TABLE-51 / 9", "D9-1");
        byte[] file = workbook(new String[]{"TABLE-51 / 9","EXT-51"}, new String[]{"D9-1","EXT-2"});
        var review = service.preview(2L, file);
        assertThat(review.matched()).isEqualTo(2);
        assertThat(review.missingLabels()).isEmpty();
        service.confirm(2L, file, review.previewToken(), true);
        verify(stock).saveAllAndFlush(argThat(items -> {
            assertThat(items).extracting(SeatTicketStock::getSeatId, SeatTicketStock::getTableId,
                    SeatTicketStock::getTicketNumber)
                    .containsExactly(tuple(null, 51L, "EXT-51"), tuple(2L, null, "EXT-2"));
            return true;
        }));
    }

    @Test
    void inventoryAndPreviousSalesCannotBeOverwritten() throws Exception {
        byte[] file = workbook(new String[]{"B9-1","0001"});
        when(issued.issuedNumbers(any())).thenReturn(List.of("0001"));
        assertThat(service.preview(2L,file).previewToken()).isNull();
        when(issued.issuedNumbers(any())).thenReturn(List.of());
        when(bookings.sumReservedQuantity(eq(2L),any())).thenReturn(1L);
        assertThat(service.preview(2L,file).inventory().blockReason()).contains("active holds");
        when(bookings.sumReservedQuantity(eq(2L),any())).thenReturn(0L);
        when(bookings.sumConfirmedQuantity(2L)).thenReturn(1L);
        assertThat(service.preview(2L,file).previewToken()).isNull();
        event.setExternalSeatTickets(true);
        when(stock.assignedSeatIds(2L)).thenReturn(Set.of(1L));
        assertThat(service.preview(2L,file).rows().getFirst().error()).contains("already");
        assertThat(service.preview(2L,workbook(new String[]{"D9-1","0002"})).previewToken()).isNotBlank();
    }

    @Test
    void rejectsChangedCodesReusedLabelsOrNewHoldsAfterPreview() throws Exception {
        byte[] file = workbook(new String[]{"B9-1","0001"});
        var review = service.preview(2L,file);
        assertThat(review.missingLabels()).containsExactly("D9-1");
        byte[] changed = workbook(new String[]{"B9-1","0001","other"});
        assertThatThrownBy(() -> service.confirm(2L,changed,review.previewToken(),true)).isInstanceOf(ConflictException.class);
        hall.getSeats().getFirst().setId(45L);
        assertThatThrownBy(() -> service.confirm(2L,file,review.previewToken(),true)).isInstanceOf(ConflictException.class);
        hall.getSeats().getFirst().setId(1L);
        when(bookings.sumReservedQuantity(eq(2L),any())).thenReturn(1L);
        assertThatThrownBy(() -> service.confirm(2L,file,review.previewToken(),true)).isInstanceOf(ConflictException.class);
        verify(stock,never()).saveAllAndFlush(any());
    }
}
