package com.eventticketing.reservation;

import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.eventticketing.catalog.domain.TableShape;
import com.eventticketing.catalog.dto.CreateEventRequest;
import com.eventticketing.catalog.dto.CreateHallLayoutRequest;
import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.CreateOrganizerRequest;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.LayoutObjectItem;
import com.eventticketing.catalog.dto.PricingItem;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.SectionItem;
import com.eventticketing.catalog.dto.SectionResponse;
import com.eventticketing.catalog.dto.SetEventPricingRequest;
import com.eventticketing.catalog.dto.SetTableOffersRequest;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.service.EventService;
import com.eventticketing.catalog.service.HallService;
import com.eventticketing.catalog.service.OrganizerService;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.security.CustomerId;
import com.eventticketing.reservation.domain.BookingSeatStatus;
import com.eventticketing.reservation.domain.BookingStatus;
import com.eventticketing.reservation.domain.SeatAvailabilityStatus;
import com.eventticketing.reservation.dto.BookingResponse;
import com.eventticketing.reservation.dto.CreateBookingRequest;
import com.eventticketing.reservation.dto.GeneralAdmissionSelection;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import com.eventticketing.reservation.service.PaymentService;
import com.eventticketing.reservation.service.ReservationService;
import com.eventticketing.reservation.service.TicketInventoryService;
import com.eventticketing.reservation.service.BookingReportService;
import com.eventticketing.reservation.service.LiveBookingReportService;
import static com.eventticketing.reservation.service.TicketWorkbookTest.workbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import com.eventticketing.support.TestDatabase;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves the inventory guards on real MySQL for seats, tables and general admission, including
 * concurrent claims, expired holds and mixed orders.
 */
@SpringBootTest
class ConcurrentBookingIntegrationTest {

    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired OrganizerService organizerService;
    @Autowired HallService hallService;
    @Autowired com.eventticketing.reservation.service.SeatBlockService blocks;

    @Test
    void individualAvailabilityAgreesAcrossEventAndMapWhenSeatsAreClosedOrHeld() {
        var organizer = organizerService.create(new CreateOrganizerRequest("Availability", "check@example.com", "+101")).id();
        var hall = hallService.create(new CreateHallRequest("Closure test", "Test street", true, 1, 3, null, null));
        var event = publishedEvent(organizer, hall, "Closure event", "12.00");
        var id = hall.seats().getFirst().id();
        var close = new com.eventticketing.reservation.service.SeatBlockService.Change(java.util.Set.of(id), true);
        var open = new com.eventticketing.reservation.service.SeatBlockService.Change(java.util.Set.of(id), false);
        assertParity(event, 3, 0);
        assertThat(blocks.update(event, close)).isEqualTo(1);
        assertThat(blocks.update(event, close)).isZero();
        assertParity(event, 2, 1);
        assertThatThrownBy(() -> reservationService.createBooking(
                new CreateBookingRequest(event, List.of(id), null), customer("refused")))
                .isInstanceOf(ConflictException.class);
        assertThat(blocks.update(event, open)).isEqualTo(1);
        assertParity(event, 3, 0);
        reservationService.createBooking(new CreateBookingRequest(event, List.of(id), null), customer("owner"));
        assertThatThrownBy(() -> blocks.update(event, close)).isInstanceOf(ConflictException.class);
        assertParity(event, 2, 0);
    }

    private void assertParity(Long event, int available, int blocked) {
        var map = reservationService.getSeatMap(event);
        var summary = reservationService.getPriceSummary(event);
        assertThat(summary).isEqualTo(map.withoutSeats());
        assertThat(summary.sections().getFirst().available()).isEqualTo(available);
        assertThat(summary.sections().getFirst().blockedCount()).isEqualTo(blocked);
        assertThat(eventService.get(event).pricing().getFirst().available()).isEqualTo(available);
    }
    @Autowired EventService eventService;
    @Autowired ReservationService reservationService;
    @Autowired PaymentService paymentService;
    @Autowired BookingSeatRepository bookingSeatRepository;
    @Autowired TicketInventoryService inventory;
    @Autowired BookingReportService reports;
    @Autowired LiveBookingReportService liveReports;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void reportCountsOrdersOnceAndSeparatesUnpaidExpiredCancelledAndPaid() {
        Long organizer = organizerService.create(
                new CreateOrganizerRequest("Report", "report@example.com", "+107")).id();
        var hall = hallService.create(new CreateHallRequest("Report hall", "X", true, 1, 6, null, null));
        var event = publishedEvent(organizer, hall, "Report test", "22");
        for (int i = 0; i < 4; i++) {
            var buyer = customer("report-buyer-" + i);
            var ids = hall.seats().stream().skip(i).limit(i == 3 ? 2 : 1).map(s -> s.id()).toList();
            var hold = reservationService.createBooking(new CreateBookingRequest(event,ids,null), buyer);
            if (i == 0) reservationService.cancelBooking(hold.id(),buyer.ref());
            if (i == 3) {
                assertThat(paymentService.pay(hold.id(),buyer.ref()).success()).isTrue();
                var paid = reports.report(null,hold.id(),"CONFIRMED","SUCCEEDED",0);
                assertThat(paid.total()).isOne();
                assertThat(paid.paidAmount()).isEqualByComparingTo(hold.totalAmount());
                assertThat(paid.rows().getFirst().issued()).isEqualTo(2);
                assertThat(paid.rows().getFirst().issue()).isNull();
                assertThat(paid.rows().getFirst().paymentAmount()).isEqualByComparingTo(hold.totalAmount());
            }
        }
        var active = reports.report(event,null,"PENDING_PAYMENT","NOT_STARTED",0);
        assertThat(active.total()).isEqualTo(2);
        long id = active.rows().getFirst().bookingId();
        jdbc.update("update booking set expires_at = '2000-01-01 00:00:00' where id = ?",id);
        var report = reports.report(event,null,null,null,0);
        assertThat(report.total()).isEqualTo(4);
        assertThat(report.quantity()).isEqualTo(5);
        assertThat(report.confirmedQuantity()).isEqualTo(2);
        assertThat(report.byStatus()).extracting(BookingReportService.StatusTotal::status)
                .containsExactlyInAnyOrder("CANCELLED","EXPIRED","PENDING_PAYMENT","CONFIRMED");
        assertThat(reports.report(event,null,"EXPIRED","NOT_STARTED",0).rows().getFirst().bookingId()).isEqualTo(id);
        assertThat(reports.report(event,null,null,"FAILED",0).rows()).isEmpty();
        var snapshot = liveReports.live(event);
        assertThat(snapshot.bookings()).extracting(LiveBookingReportService.Order::bookingStatus)
                .containsExactlyInAnyOrder("PENDING_PAYMENT", "CONFIRMED");
        assertThat(snapshot.bookings()).extracting(LiveBookingReportService.Order::paymentStatus)
                .containsExactlyInAnyOrder("NOT_STARTED", "SUCCEEDED");
        assertThat(snapshot.map().reservedCount()).isOne();
        assertThat(snapshot.map().bookedCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject("select status from booking where id = ?",String.class,id))
                .isEqualTo("PENDING_PAYMENT");
    }

    @Test
    void paginationKeepsFilteredTotalsAndStableNewestFirstOrder() {
        Long organizer = organizerService.create(
                new CreateOrganizerRequest("Pages", "pages@example.com", "+108")).id();
        var hall = hallService.create(new CreateHallRequest("Pages hall", "Y", false, null, null, null, 99));
        var event = publishedEvent(organizer, hall, "Pages test", "10");
        long section = hall.sections().getFirst().id();
        var buyer = customer("pages-buyer");
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 26; i++) {
            var booking = reservationService.createBooking(gaOnly(event,section,2),buyer);
            ids.add(booking.id());
            reservationService.cancelBooking(booking.id(),buyer.ref());
        }
        var first = reports.report(event,null,"CANCELLED",null,0);
        var last = reports.report(event,null,"CANCELLED",null,1);
        assertThat(first.total()).isEqualTo(26);
        assertThat(first.quantity()).isEqualTo(52);
        assertThat(last.quantity()).isEqualTo(first.quantity());
        assertThat(first.rows()).extracting(BookingReportService.Row::bookingId)
                .containsExactlyElementsOf(ids.reversed().subList(0,25));
        assertThat(last.rows()).extracting(BookingReportService.Row::bookingId).containsExactly(ids.getFirst());
    }

    @Test
    void verifiedExternalInventoryControlsPricingAssignmentEditingAndIssuance() throws Exception {
        Long organizer = organizerService.create(
                new CreateOrganizerRequest("Tickets", "tickets@example.com", "+106")).id();
        HallResponse hall = hallService.create(new CreateHallRequest(
                "Ticket Hall", "1 Main St", true, 1, 3, null, null));
        long event = publishedEvent(organizer, hall, "Numbered", "23");
        long other = publishedEvent(organizer, hall, "Separate night", "24", Instant.now().plus(3, ChronoUnit.DAYS));
        var a = hall.seats().get(0);
        var b = hall.seats().get(1);
        var c = hall.seats().get(2);
        byte[] file = workbook(new String[]{a.label(), "001-External"}, new String[]{b.label(), "002", "CODE002"});
        var preview = inventory.preview(event, file);
        assertThat(preview.matched()).isEqualTo(2);
        assertThat(preview.missingLabels()).containsExactly(c.label());
        assertThat(preview.inventory().external()).isFalse();
        assertThat(race(2, n -> inventory.confirm(event, file, preview.previewToken(), true))).isEqualTo(1);
        assertThat(inventory.inventory(event).assigned()).isEqualTo(2);
        assertThat(eventService.get(event).pricing().getFirst().available()).isEqualTo(2);
        assertThat(eventService.get(other).pricing().getFirst().available()).isEqualTo(3);
        assertThat(inventory.preview(other, file).previewToken()).isNull();
        var buyer = customer("external-shopper");
        var hold = reservationService.createBooking(new CreateBookingRequest(event, List.of(a.id()), null), buyer);
        assertThat(hold.tickets()).isEmpty();
        assertThatThrownBy(() -> reservationService.changeSeats(hold.id(), buyer.ref(), List.of(c.id())))
                .isInstanceOf(ConflictException.class);
        reservationService.changeSeats(hold.id(), buyer.ref(), List.of(b.id()));
        assertThat(paymentService.pay(hold.id(), buyer.ref()).success()).isTrue();
        var tickets = reservationService.getBooking(hold.id(), buyer.ref()).tickets();
        assertThat(tickets).hasSize(1);
        assertThat(tickets.getFirst().ticketNumber()).isEqualTo("002");
        assertThat(tickets.getFirst().barcode()).isEqualTo("CODE002");
        assertThat(inventory.inventory(event).issued()).isEqualTo(1);
        byte[] fill = workbook(new String[]{c.label(), "003"});
        inventory.confirm(event, fill, inventory.preview(event,fill).previewToken(), true);
        assertThat(reservationService.getSeatMap(event).availableCount()).isEqualTo(2);
        assertThat(eventService.get(event).pricing().getFirst().available()).isEqualTo(2);
        var renamed = hall.seats().stream().map(s -> new SeatEditItem(s.id(), "Z"+s.label(), s.rowLabel(),
                s.rowIndex(), s.seatNumber(), s.layoutX(), s.layoutY(), s.rotationDegrees(),
                s.layoutWidth(), s.layoutHeight(), s.sectionName())).toList();
        assertThatThrownBy(() -> hallService.updateSeats(hall.id(), new UpdateHallSeatsRequest(
                hall.layoutWidth(), hall.layoutHeight(), renamed, null, null)))
                .hasMessageContaining("Cannot rename");
    }

    @Test
    void confirmedSurfaceRemovalReleasesTableAndSectionForeignKeysAndRollsBackForLiveSales() {
        var remove = new UpdateHallSeatsRequest(900, 600, List.of(), List.of(), List.of(),
                null, null, null, List.of(), null, null, null, List.of("floor"));
        var chair = new SeatEditItem(null, "D1", "D", 1, 1, 200, 255, 0, 20, 20,
                "Dining", "dining", null, null, "A", "floor");
        var draft = hallService.create(new CreateHallRequest("Surface removal", "X", true, null, null, null, null));
        hallService.updateSeats(draft.id(), new UpdateHallSeatsRequest(900, 600, List.of(chair),
                List.of(table("A", 180, 1, "INDIVIDUAL_SEATS", "PER_SEAT")), List.of(tableSection()),
                null, null, null, List.of(BookingLayouts.floor())));
        hallService.updateSeats(draft.id(), remove);
        var reopened = hallService.get(draft.id());
        assertThat(reopened.stands()).isEmpty();
        assertThat(reopened.sections()).isEmpty();
        assertThat(reopened.layoutObjects()).isEmpty();
        assertThat(reopened.seats()).isEmpty();
        assertThat(reopened.capacity()).isZero();

        var organizer = organizerService.create(new CreateOrganizerRequest(
                "Live removal", "live-removal@example.com", "+147")).id();
        var individual = new SeatEditItem(null, "D1", "D", 1, 1, 200, 255, 0, 20, 20,
                "Dining", "dining", null, null, null, "floor");
        var live = hallService.updateSeats(draft.id(), new UpdateHallSeatsRequest(900, 600, List.of(individual),
                List.of(), List.of(tableSection()), null, null, null, List.of(BookingLayouts.floor())));
        var event = publishedEvent(organizer, live, "Live seats", "30");
        var originalPricing = eventService.get(event).pricing();
        assertThat(originalPricing).hasSize(1);
        assertThatThrownBy(() -> hallService.updateSeats(live.id(), remove))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("published event");
        assertThat(eventService.get(event).pricing()).isEqualTo(originalPricing);
        var seatId = live.seats().getFirst().id();
        assertThat(hallService.get(live.id()).seats().getFirst().id()).isEqualTo(seatId);
        reservationService.createBooking(new CreateBookingRequest(event, List.of(seatId), null),
                customer("surface-holder"));
        assertThatThrownBy(() -> hallService.updateSeats(live.id(), remove))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("bookings");
        assertThat(hallService.get(live.id()).stands()).hasSize(1);
    }

    @Test
    void onlyOneBookingWinsTheSameSeat() throws Exception {
        Long organizerId = organizerService.create(
                new CreateOrganizerRequest("Acme Events", "acme@example.com", "+100")).id();

        HallResponse hall = hallService.create(new CreateHallRequest(
                "Small Hall", "1 Main St", true, 1, 1, null, null));
        Long seatId = hall.seats().get(0).id();
        Long eventId = publishedEvent(organizerId, hall, "Gala", "100.00");

        int successes = race(8, n -> reservationService.createBooking(
                new CreateBookingRequest(eventId, List.of(seatId), null), customer("user-" + n)));

        assertThat(successes).isEqualTo(1);
        assertThat(bookingSeatRepository.countByEventIdAndStatus(eventId, BookingSeatStatus.HELD)).isEqualTo(1);
    }

    @Test
    void chairlessTableHasOneWinnerReopensAfterExpiryAndIssuesOneGroupPass() throws Exception {
        var organizer = organizerService.create(
                new CreateOrganizerRequest("Dining", "dining@example.com", "+109")).id();
        var empty = hallService.create(new CreateHallRequest("Dining hall", "X", true, null, null, null, null));
        hallService.updateSeats(empty.id(), new UpdateHallSeatsRequest(900, 600, List.of(),
                List.of(table("A", 180, 4, "WHOLE_TABLE", "PER_TABLE")), List.of(tableSection()), null, null, null, List.of(BookingLayouts.floor())));
        var hall = hallService.get(empty.id());
        assertThat(hall.seats()).isEmpty();
        assertThat(hall.capacity()).isEqualTo(4);
        var table = hall.layoutObjects().getFirst();
        assertThat(table.sectionId()).isEqualTo(hall.sections().getFirst().id());
        var event = publishedEvent(organizer, hall, "Dinner", "75");
        var request = new CreateBookingRequest(event, null, null, null, List.of(table.id()));
        assertThat(eventService.get(event).tables().getFirst().status()).isEqualTo(SeatAvailabilityStatus.AVAILABLE);

        var winner = new AtomicReference<BookingResponse>();
        assertThat(race(6, n -> winner.set(reservationService.createBooking(request, customer("dining-" + n)))))
                .isOne();
        var held = winner.get();
        assertThat(held.seats()).isEmpty();
        assertThat(held.tables()).singleElement().satisfies(t -> assertThat(t.tableId()).isEqualTo(table.id()));
        assertThat(held.quantity()).isEqualTo(4);
        assertThat(held.totalAmount()).isEqualByComparingTo("77");
        assertThat(reservationService.getSeatMap(event).tables().getFirst().status())
                .isEqualTo(SeatAvailabilityStatus.RESERVED);

        jdbc.update("update booking set expires_at = '2000-01-01 00:00:00' where id = ?", held.id());
        assertThat(eventService.get(event).tables().getFirst().status()).isEqualTo(SeatAvailabilityStatus.AVAILABLE);
        var buyer = customer("next-diner");
        var next = reservationService.createBooking(request, buyer);
        assertThat(reservationService.getBooking(held.id(), held.customerRef()).status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(paymentService.pay(next.id(), buyer.ref()).success()).isTrue();
        assertThat(reservationService.getBooking(next.id(), buyer.ref()).tickets()).singleElement().satisfies(t -> {
            assertThat(t.tableId()).isEqualTo(table.id());
            assertThat(t.seatId()).isNull();
            assertThat(t.guestCount()).isEqualTo(4);
        });
        assertThat(eventService.get(event).tables().getFirst().status()).isEqualTo(SeatAvailabilityStatus.BOOKED);
        assertThat(liveReports.live(event).bookings()).singleElement().satisfies(order ->
                assertThat(order.tableIds()).containsExactly(table.id()));
        assertThatThrownBy(() -> reservationService.createBooking(request, customer("late-diner")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("SOLD_OUT");
    }

    @Test
    void importedPassCoversEveryChairWhileSeatTicketsRequireACompleteSet() throws Exception {
        var organizer = organizerService.create(
                new CreateOrganizerRequest("Banquet", "banquet@example.com", "+111")).id();
        var empty = hallService.create(new CreateHallRequest("Banquet", "X", true, null, null, null, null));
        var seats = new ArrayList<SeatEditItem>();
        for (int i = 1; i <= 4; i++) {
            seats.add(new SeatEditItem(null, "D" + i, "D", 1, i, 130 + 70 * i, 255, 0, 20, 20,
                    "Dining", "dining", null, null, i <= 2 ? "A" : "B", "floor"));
        }
        hallService.updateSeats(empty.id(), new UpdateHallSeatsRequest(900, 600, seats, List.of(
                table("A", 180, 2, "WHOLE_TABLE", "PER_TABLE"),
                table("B", 320, 2, "WHOLE_TABLE", "PER_SEAT")), List.of(tableSection()), null, null, null, List.of(BookingLayouts.floor())));
        var hall = hallService.get(empty.id());
        long event = publishedEvent(organizer, hall, "Banquet", "50");
        var first = hall.layoutObjects().stream().filter(t -> "A".equals(t.tableKey())).findFirst().orElseThrow().id();
        var second = hall.layoutObjects().stream().filter(t -> "B".equals(t.tableKey())).findFirst().orElseThrow().id();
        byte[] partial = workbook(new String[]{"TABLE-" + first + " / A", "BANQUET-A"}, new String[]{"D3", "BANQUET-B3"});
        inventory.confirm(event, partial, inventory.preview(event, partial).previewToken(), true);
        var buyer = customer("banquet-buyer");
        var both = new CreateBookingRequest(event, null, null, null, List.of(first, second));
        var offers = eventService.get(event).tables();
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var publicPass = mapper.valueToTree(offers.stream().filter(t -> t.offer().tableId().equals(first))
                .findFirst().orElseThrow());
        assertThat(publicPass.path("tableId").asLong()).isEqualTo(first);
        assertThat(publicPass.path("seatIds").size()).isEqualTo(2);
        assertThat(publicPass.path("status").asText()).isEqualTo("AVAILABLE");
        assertThat(offers.stream().filter(t -> t.offer().tableId().equals(second)).findFirst().orElseThrow()
                .ticketMissing()).isTrue();
        assertThatThrownBy(() -> reservationService.createBooking(both, buyer)).isInstanceOf(ConflictException.class);
        assertThat(liveReports.live(event).bookings()).isEmpty();

        byte[] rest = workbook(new String[]{"D4", "BANQUET-B4"});
        inventory.confirm(event, rest, inventory.preview(event, rest).previewToken(), true);
        var held = reservationService.createBooking(both, buyer);
        assertThat(held.seats()).isEmpty();
        assertThat(held.quantity()).isEqualTo(4);
        assertThat(held.totalAmount()).isEqualByComparingTo("106");
        assertThatThrownBy(() -> reservationService.changeItems(held.id(), buyer.ref(), List.of(), List.of()))
                .isInstanceOf(ConflictException.class);
        assertThat(paymentService.pay(held.id(), buyer.ref()).success()).isTrue();
        var paid = reservationService.getBooking(held.id(), buyer.ref());
        assertThat(paid.tickets()).extracting(t -> t.ticketNumber())
                .containsExactlyInAnyOrder("BANQUET-A", "BANQUET-B3", "BANQUET-B4");
        assertThat(paid.tickets()).extracting(t -> t.guestCount()).containsExactlyInAnyOrder(2, 1, 1);
        assertThat(inventory.inventory(event).issued()).isEqualTo(3);
        var row = reports.report(event, held.id(), "CONFIRMED", "SUCCEEDED", 0).rows().getFirst();
        assertThat(row.quantity()).isEqualTo(4);
        assertThat(row.issued()).isEqualTo(3);
        assertThat(row.issue()).isNull();
    }

    @Test
    void onlyWholeTableIsAdvertisedAtItsActualPriceAndMustFitTheEventLimit() {
        var organizer = organizerService.create(
                new CreateOrganizerRequest("Table show", "show@example.com", "+112")).id();
        var empty = hallService.create(new CreateHallRequest("Lounge", "X", true, null, null, null, null));
        hallService.updateSeats(empty.id(), new UpdateHallSeatsRequest(900, 600, List.of(),
                List.of(table("A", 180, 4, "WHOLE_TABLE", "PER_TABLE")), List.of(tableSection()), null, null, null, List.of(BookingLayouts.floor())));
        var hall = hallService.get(empty.id());
        var tableId = hall.layoutObjects().getFirst().id();
        var start = Instant.now().plus(2, ChronoUnit.DAYS);
        var limited = new CreateEventRequest("Table show", "desc", "Music", null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS), organizer, hall.id(), null, 3, null);
        var event = eventService.create(limited).id();
        eventService.setPricing(event, new SetEventPricingRequest(List.of(
                new PricingItem(hall.sections().getFirst().id(), new BigDecimal("10")))));
        assertThatThrownBy(() -> eventService.setTables(event, new SetTableOffersRequest(List.of(
                new SetTableOffersRequest.Item(tableId, "INDIVIDUAL_SEATS", "PER_SEAT", null)))))
                .isInstanceOf(BusinessRuleException.class);
        eventService.setTables(event, new SetTableOffersRequest(List.of(
                new SetTableOffersRequest.Item(tableId, "WHOLE_TABLE", "PER_TABLE", new BigDecimal("85")))));
        assertThatThrownBy(() -> eventService.updateStatus(event, EventStatus.PUBLISHED))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("guest limit");
        eventService.update(event, new CreateEventRequest("Table show", "desc", "Music", null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS), organizer, hall.id(), null, 4, null));
        eventService.updateStatus(event, EventStatus.PUBLISHED);
        assertThatThrownBy(() -> eventService.update(event, limited)).isInstanceOf(BusinessRuleException.class);
        assertThat(eventService.listAvailable().stream().filter(e -> e.id().equals(event)).findFirst().orElseThrow()
                .startingPrice()).isEqualByComparingTo("85");
        assertThatThrownBy(() -> eventService.setTables(event, new SetTableOffersRequest(List.of())))
                .isInstanceOf(BusinessRuleException.class);
        eventService.updateStatus(event, EventStatus.SOLD_OUT);
        assertThat(reservationService.getSeatMap(event).tables().getFirst().status())
                .isNotEqualTo(SeatAvailabilityStatus.AVAILABLE);
        var occupancy = liveReports.live(event);
        assertThat(occupancy.bookings()).isEmpty();
        assertThat(occupancy.map().tables().getFirst().status()).isEqualTo(SeatAvailabilityStatus.AVAILABLE);
    }

    @Test
    void eventCanBundleOneTableKeepTheNextIndividualAndSellBothWithGeneralAdmission() {
        var organizer = organizerService.create(
                new CreateOrganizerRequest("Supper", "supper@example.com", "+110")).id();
        var empty = hallService.create(new CreateHallRequest("Supper hall", "Y", true, null, null, null, null));
        var seats = new ArrayList<SeatEditItem>();
        for (int i = 1; i <= 4; i++) {
            seats.add(new SeatEditItem(null, "S" + i, "S", 1, i, 130 + 70 * i, 255, 0, 20, 20,
                    "Dining", "dining", null, null, i <= 2 ? "A" : "B", "floor"));
        }
        var ga = new SectionItem(null, "Standing", SectionBookingMode.GENERAL_ADMISSION, 3,
                SectionShape.RECTANGLE, List.of(), null, "#22C55E", "ga", BigDecimal.ONE, null, "standing");
        hallService.updateSeats(empty.id(), new UpdateHallSeatsRequest(900, 600, seats, List.of(
                table("A", 180, 2, "INDIVIDUAL_SEATS", "PER_SEAT"),
                table("B", 320, 2, "INDIVIDUAL_SEATS", "PER_SEAT")), List.of(tableSection(), ga),
                null, null, null, List.of(BookingLayouts.floor(), BookingLayouts.standingArea(false))));
        var hall = hallService.get(empty.id());
        assertThat(hall.capacity()).isEqualTo(7);
        var tableId = hall.layoutObjects().stream().filter(o -> "A".equals(o.tableKey())).findFirst().orElseThrow().id();
        var bundled = hall.seats().stream().filter(s -> "A".equals(s.tableKey())).map(s -> s.id()).toList();
        var singles = hall.seats().stream().filter(s -> "B".equals(s.tableKey())).map(s -> s.id()).toList();
        var dining = sectionId(hall, SectionBookingMode.SEATED);
        var standing = sectionId(hall, SectionBookingMode.GENERAL_ADMISSION);
        var start = Instant.now().plus(2, ChronoUnit.DAYS);
        var event = eventService.create(new CreateEventRequest(
                "Supper", "desc", "Music", null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS), organizer, hall.id(), null)).id();
        eventService.setPricing(event, new SetEventPricingRequest(List.of(
                new PricingItem(dining, new BigDecimal("25")), new PricingItem(standing, new BigDecimal("5")))));
        eventService.setTables(event, new SetTableOffersRequest(List.of(
                new SetTableOffersRequest.Item(tableId, "WHOLE_TABLE", "PER_SEAT", new BigDecimal("80")))));
        eventService.updateStatus(event, EventStatus.PUBLISHED);
        var map = reservationService.getSeatMap(event);
        assertThat(map.availableCount()).isEqualTo(4);
        assertThat(map.sections().stream().filter(s -> s.id().equals(dining)).findFirst().orElseThrow().available())
                .isEqualTo(2);
        assertThat(map.tables()).singleElement().satisfies(t ->
                assertThat(t.offer().seatIds()).containsExactlyInAnyOrderElementsOf(bundled));
        assertThatThrownBy(() -> reservationService.createBooking(
                new CreateBookingRequest(event, List.of(bundled.getFirst()), null), customer("half-table")))
                .isInstanceOf(BusinessRuleException.class);

        var buyer = customer("supper-buyer");
        var admission = List.of(new GeneralAdmissionSelection(standing, 1));
        assertThatThrownBy(() -> reservationService.createBooking(new CreateBookingRequest(event, null,
                List.of(new GeneralAdmissionSelection(standing, 9)), null, List.of(tableId)), buyer))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("including guests");
        assertThatThrownBy(() -> reservationService.createBooking(new CreateBookingRequest(event, null,
                null, null, List.of(tableId, tableId)), buyer))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("unique");
        var held = reservationService.createBooking(new CreateBookingRequest(event, null, admission,
                List.of(new CreateBookingRequest.SeatedSection(dining, 2)), List.of(tableId)), buyer);
        assertThat(held.seats()).extracting(s -> s.seatId()).containsExactlyInAnyOrderElementsOf(singles);
        assertThat(held.tables().getFirst().seatIds()).containsExactlyInAnyOrderElementsOf(bundled);
        assertThat(bookingSeatRepository.countByEventIdAndStatus(event, BookingSeatStatus.HELD)).isEqualTo(4);
        assertThat(held.quantity()).isEqualTo(5);
        assertThat(held.serviceFee()).isEqualByComparingTo("9");
        assertThat(held.totalAmount()).isEqualByComparingTo("144");

        var reduced = reservationService.changeItems(held.id(), buyer.ref(), singles, admission, List.of());
        assertThat(reduced.tables()).isEmpty();
        assertThat(reduced.totalAmount()).isEqualByComparingTo("60");
        assertThat(bookingSeatRepository.countByEventIdAndStatus(event, BookingSeatStatus.HELD)).isEqualTo(2);
        assertThat(eventService.get(event).tables().getFirst().status()).isEqualTo(SeatAvailabilityStatus.AVAILABLE);
        var restored = reservationService.changeItems(held.id(), buyer.ref(), singles, admission, List.of(tableId));
        assertThat(restored.totalAmount()).isEqualByComparingTo(held.totalAmount());
        assertThat(paymentService.pay(held.id(), buyer.ref()).success()).isTrue();
        var paid = reservationService.getBooking(held.id(), buyer.ref());
        assertThat(paid.tickets()).hasSize(5);
        assertThat(paid.tickets()).filteredOn(t -> tableId.equals(t.tableId()))
                .extracting(t -> t.seatId()).containsExactlyInAnyOrderElementsOf(bundled);
        assertThat(paid.tickets()).filteredOn(t -> standing.equals(t.sectionId())).hasSize(1);
        assertThat(bookingSeatRepository.countByEventIdAndStatus(event, BookingSeatStatus.BOOKED)).isEqualTo(4);
    }

    @Test
    void changingAnUnusedTableRequiresConfirmationAndKeepsTheOtherTableBooked() {
        var organizer = organizerService.create(new CreateOrganizerRequest(
                "Dining edits", "dining-edits@example.com", "+121")).id();
        var hall = diningHallForEdits();
        var event = publishedEvent(organizer, hall, "Dinner with tables", "50");
        var tableA = hall.layoutObjects().stream().filter(t -> "A".equals(t.tableKey())).findFirst().orElseThrow();
        var buyer = customer("chairless-dinner");
        var held = reservationService.createBooking(
                new CreateBookingRequest(event, null, null, null, List.of(tableA.id())), buyer);

        // A is held as one chairless table. B is still sold by the seat.
        assertThatThrownBy(() -> hallService.updateSeats(hall.id(), tableEdit(hall, "A", "WHOLE_TABLE", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageStartingWith("Confirm table changes:");
        assertThat(hallService.get(hall.id()).layoutObjects()).isEqualTo(hall.layoutObjects());
        assertThat(reservationService.getSeatMap(event).tables()).hasSize(1);

        var saved = hallService.updateSeats(hall.id(), tableEdit(hall, "A", "WHOLE_TABLE", true));
        var offers = reservationService.getSeatMap(event).tables();
        assertThat(offers).hasSize(2);
        assertThat(reservationService.getPriceSummary(event))
                .isEqualTo(reservationService.getSeatMap(event).withoutSeats());
        assertThat(offers).filteredOn(t -> t.offer().tableId().equals(tableA.id())).singleElement()
                .satisfies(t -> assertThat(t.status()).isEqualTo(SeatAvailabilityStatus.RESERVED));
        assertThat(offers).filteredOn(t -> t.offer().label().equals("B")).singleElement().satisfies(t -> {
            assertThat(t.status()).isEqualTo(SeatAvailabilityStatus.AVAILABLE);
            assertThat(t.offer().seatIds()).containsExactlyInAnyOrderElementsOf(
                    hall.seats().stream().map(s -> s.id()).toList());
        });

        // Confirmation cannot override a hold. B's otherwise valid change must also roll back.
        var blocked = tableEdit(saved, "Renamed A", "INDIVIDUAL_SEATS", true);
        assertThatThrownBy(() -> hallService.updateSeats(hall.id(), blocked))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(hallService.get(hall.id()).layoutObjects()).isEqualTo(saved.layoutObjects());
        var unchanged = reservationService.getBooking(held.id(), buyer.ref());
        assertThat(unchanged.tables()).isEqualTo(held.tables());
        assertThat(unchanged.totalAmount()).isEqualByComparingTo(held.totalAmount());
        assertThat(unchanged.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(paymentService.pay(held.id(), buyer.ref()).success()).isTrue();
        assertThatThrownBy(() -> hallService.updateSeats(hall.id(), blocked))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(reservationService.getBooking(held.id(), buyer.ref()).tickets()).singleElement().satisfies(t -> {
            assertThat(t.tableId()).isEqualTo(tableA.id());
            assertThat(t.tableLabel()).isEqualTo("A");
            assertThat(t.guestCount()).isEqualTo(4);
        });
    }

    @Test
    void aSeatClaimedAfterThePromptPreventsConvertingItsTableOnConfirmation() {
        var organizer = organizerService.create(new CreateOrganizerRequest(
                "Late hold", "late-hold@example.com", "+122")).id();
        var hall = diningHallForEdits();
        var event = publishedEvent(organizer, hall, "Dining by the seat", "25");
        assertThatThrownBy(() -> hallService.updateSeats(hall.id(), tableEdit(hall, "A", "WHOLE_TABLE", false)))
                .isInstanceOf(BusinessRuleException.class).hasMessageStartingWith("Confirm table changes:");

        var buyer = customer("individual-dinner");
        var seat = hall.seats().getFirst();
        var held = reservationService.createBooking(new CreateBookingRequest(event, List.of(seat.id()), null), buyer);
        assertThatThrownBy(() -> hallService.updateSeats(hall.id(), tableEdit(hall, "A", "WHOLE_TABLE", true)))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(hallService.get(hall.id()).layoutObjects()).isEqualTo(hall.layoutObjects());
        assertThat(reservationService.getSeatMap(event).tables()).hasSize(1);
        assertThat(paymentService.pay(held.id(), buyer.ref()).success()).isTrue();
        assertThat(reservationService.getBooking(held.id(), buyer.ref()).tickets()).singleElement()
                .satisfies(t -> assertThat(t.seatId()).isEqualTo(seat.id()));
    }

    private HallResponse diningHallForEdits() {
        var empty = hallService.create(new CreateHallRequest("Dining edits", "Y", true, null, null, null, null));
        var seats = List.of(
                new SeatEditItem(null, "D1", "D", 1, 1, 340, 255, 0, 20, 20, "Dining", "dining", null, null, "B", "floor"),
                new SeatEditItem(null, "D2", "D", 1, 2, 410, 255, 0, 20, 20, "Dining", "dining", null, null, "B", "floor"));
        hallService.updateSeats(empty.id(), new UpdateHallSeatsRequest(900, 600, seats, List.of(
                table("A", 180, 4, "WHOLE_TABLE", "PER_TABLE"),
                table("B", 320, 2, "INDIVIDUAL_SEATS", "PER_SEAT")), List.of(tableSection()), null, null, null, List.of(BookingLayouts.floor())));
        return hallService.get(empty.id());
    }

    private static UpdateHallSeatsRequest tableEdit(HallResponse hall, String labelA, String saleB, Boolean confirm) {
        var section = hall.sections().getFirst();
        var dining = new SectionItem(section.id(), section.name(), section.bookingMode(), section.capacity(),
                section.shapeKind(), section.points(), null, section.color(), "dining", section.serviceFeePerTicket(), null, section.surfaceKey());
        var seats = hall.seats().stream().map(s -> new SeatEditItem(s.id(), s.label(), s.rowLabel(), s.rowIndex(),
                s.seatNumber(), s.layoutX(), s.layoutY(), s.rotationDegrees(), s.layoutWidth(), s.layoutHeight(),
                s.sectionName(), "dining", null, null, s.tableKey(), s.standKey())).toList();
        var objects = hall.layoutObjects().stream().map(t -> new LayoutObjectItem(t.id(), t.objectType(), t.shape(),
                "A".equals(t.tableKey()) ? labelA : t.label(), t.layoutX(), t.layoutY(), t.layoutZ(),
                t.rotationDegrees(), t.layoutWidth(), t.layoutDepth(), t.objectHeight(), t.tableKey(), "dining",
                t.guestCapacity(), "B".equals(t.tableKey()) ? saleB : t.sellingMode(), t.ticketMode())).toList();
        return new UpdateHallSeatsRequest(hall.layoutWidth(), hall.layoutHeight(), seats, objects,
                List.of(dining), null, null, confirm, hall.stands());
    }

    private static SectionItem tableSection() {
        return new SectionItem(null, "Dining", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE,
                List.of(new PointItem(100, 100), new PointItem(600, 100),
                        new PointItem(600, 350), new PointItem(100, 350)),
                null, "#224466", "dining", new BigDecimal("2"), null, "floor");
    }

    private static LayoutObjectItem table(String key, int x, int guests, String sale, String issue) {
        return new LayoutObjectItem(null, LayoutObjectType.TABLE, TableShape.RECTANGLE, key,
                x, 175, 0, 0, 120, 60, 30, key, "dining", guests, sale, issue);
    }

    /** GA tickets have no unique index; only the event lock stands between buyers and overselling. */
    @Test
    void lastGeneralAdmissionTicketsGoToExactlyAsManyBuyersAsThereAreTickets() throws Exception {
        Long organizerId = organizerService.create(
                new CreateOrganizerRequest("Rush Events", "rush@example.com", "+103")).id();
        HallResponse hall = hallService.create(new CreateHallRequest(
                "Rush Arena", "4 Main St", false, null, null, null, 3));
        Long gaSectionId = hall.sections().get(0).id();
        Long eventId = publishedEvent(organizerId, hall, "Rush Show", "10.00");
        assertThat(reservationService.getPriceSummary(eventId))
                .isEqualTo(reservationService.getSeatMap(eventId).withoutSeats());

        int successes = race(10, n -> reservationService.createBooking(
                gaOnly(eventId, gaSectionId, 1), customer("rush-" + n)));

        assertThat(successes).isEqualTo(3);
        assertThatThrownBy(() -> reservationService.createBooking(gaOnly(eventId, gaSectionId, 1), customer("late")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void sameNameSectionsRoundTripWithIndependentPricesAndSeatAssignments() {
        HallResponse created = hallService.create(new CreateHallRequest(
                "Twin Hall", "7 Main St", true, 1, 2, null, null));
        var sections = new ArrayList<SectionItem>();
        var seats = new ArrayList<SeatEditItem>();
        for (int i = 0; i < 2; i++) {
            int x = 100 + i * 300;
            String key = "zone-" + i;
            sections.add(new SectionItem(i == 0 ? created.sections().getFirst().id() : null,
                    "VIP", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE,
                    List.of(new PointItem(x, 200), new PointItem(x + 160, 200),
                            new PointItem(x + 160, 350), new PointItem(x, 350)),
                    null, "#224466", key, BigDecimal.ZERO, null, "floor"));
            var seat = created.seats().get(i);
            seats.add(new SeatEditItem(seat.id(), seat.label(), seat.rowLabel(), seat.rowIndex(),
                    seat.seatNumber(), x + 50, 250, 0, 20, 20, "VIP", key, null, null, null, "floor"));
        }
        hallService.updateSeats(created.id(), new UpdateHallSeatsRequest(900, 600, seats, null, sections,
                null, null, null, List.of(BookingLayouts.floor())));
        var hall = hallService.get(created.id());
        assertThat(hall.sections()).extracting(SectionResponse::name).containsExactly("VIP", "VIP");
        var left = hall.seats().stream().filter(s -> s.layoutX() == 150).findFirst().orElseThrow();
        var right = hall.seats().stream().filter(s -> s.layoutX() == 450).findFirst().orElseThrow();
        assertThat(left.sectionId()).isEqualTo(created.sections().getFirst().id());
        assertThat(right.sectionId()).isNotNull().isNotEqualTo(left.sectionId());
        Long organizer = organizerService.create(new CreateOrganizerRequest(
                "Twin Events", "twin@example.com", "+105")).id();
        Instant start = Instant.now().plus(4, ChronoUnit.DAYS);
        Long eventId = eventService.create(new CreateEventRequest(
                "Twin Show", "desc", "Music", null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS), organizer, hall.id(), null)).id();
        eventService.setPricing(eventId, new SetEventPricingRequest(List.of(
                new PricingItem(right.sectionId(), new BigDecimal("45.00")),
                new PricingItem(left.sectionId(), new BigDecimal("20.00")))));
        eventService.updateStatus(eventId, EventStatus.PUBLISHED);
        var map = reservationService.getSeatMap(eventId);
        assertThat(map.seats()).hasSize(2).allSatisfy(s -> {
            assertThat(s.sectionName()).isEqualTo("VIP");
            assertThat(s.price()).isEqualByComparingTo(s.sectionId().equals(left.sectionId()) ? "20" : "45");
        });
        var buyer = customer("twin-buyer");
        var held = reservationService.createBooking(new CreateBookingRequest(eventId, null, null,
                List.of(new CreateBookingRequest.SeatedSection(right.sectionId(), 1))), buyer);
        assertThat(held.seats().getFirst().seatId()).isEqualTo(right.id());
        assertThat(held.totalAmount()).isEqualByComparingTo("45");
        var swapped = reservationService.changeItems(held.id(), buyer.ref(), List.of(left.id()), null);
        assertThat(swapped.seats().getFirst().sectionId()).isEqualTo(left.sectionId());
        assertThat(swapped.totalAmount()).isEqualByComparingTo("20");
    }

    @Test
    void mixedSeatsAndGeneralAdmissionOrderIsHeldEditedAndPaid() {
        Long organizerId = organizerService.create(
                new CreateOrganizerRequest("Mixed Events", "mixed@example.com", "+104")).id();
        HallResponse created = hallService.create(new CreateHallRequest(
                "Mixed Hall", "5 Main St", true, 1, 2, null, null));
        HallResponse hall = addGaSection(created, "Standing", 3);
        Long seatedSectionId = sectionId(hall, SectionBookingMode.SEATED);
        Long gaSectionId = sectionId(hall, SectionBookingMode.GENERAL_ADMISSION);
        assertThat(hall.capacity()).isEqualTo(5);

        Instant start = Instant.now().plus(3, ChronoUnit.DAYS);
        Long eventId = eventService.create(new CreateEventRequest(
                "Mixed Show", "desc", "Music", null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS),
                organizerId, hall.id(), null)).id();
        eventService.setPricing(eventId, new SetEventPricingRequest(List.of(
                new PricingItem(seatedSectionId, new BigDecimal("30.00")),
                new PricingItem(gaSectionId, new BigDecimal("10.00")))));
        eventService.updateStatus(eventId, EventStatus.PUBLISHED);
        assertThat(eventService.get(eventId).maxCapacity()).isEqualTo(5);

        Long firstSeat = hall.seats().get(0).id();
        Long secondSeat = hall.seats().get(1).id();
        CustomerId buyer = customer("mixed-buyer");

        BookingResponse held = reservationService.createBooking(new CreateBookingRequest(eventId,
                List.of(firstSeat), List.of(new GeneralAdmissionSelection(gaSectionId, 2))), buyer);
        assertThat(held.quantity()).isEqualTo(3);
        assertThat(held.totalAmount()).isEqualByComparingTo("53.00");

        // Compare both sides at the persisted DATETIME(6) precision.
        Instant deadline = reservationService.getBooking(held.id(), buyer.ref()).expiresAt();
        BookingResponse edited = reservationService.changeItems(held.id(), buyer.ref(),
                List.of(secondSeat), List.of(new GeneralAdmissionSelection(gaSectionId, 3)));
        assertThat(edited.seats()).extracting(s -> s.seatId()).containsExactly(secondSeat);
        assertThat(edited.totalAmount()).isEqualByComparingTo("64.00");
        assertThat(edited.expiresAt()).isEqualTo(deadline);
        var snapshot = liveReports.live(eventId);
        assertThat(snapshot.bookings()).singleElement().satisfies(order -> {
            assertThat(order.bookingId()).isEqualTo(held.id());
            assertThat(order.seatIds()).containsExactly(secondSeat);
            assertThat(order.generalAdmission()).containsExactly(new LiveBookingReportService.Admission(gaSectionId, 3));
            assertThat(order.quantity()).isEqualTo(4);
            assertThat(order.totalAmount()).isEqualByComparingTo(edited.totalAmount());
            assertThat(order.expiresAt()).isEqualTo(deadline);
        });

        // All three GA tickets are held, so nobody else can get one, but the freed seat is open.
        assertThatThrownBy(() -> reservationService.createBooking(gaOnly(eventId, gaSectionId, 1), customer("other")))
                .isInstanceOf(ConflictException.class);
        assertThat(reservationService.createBooking(
                new CreateBookingRequest(eventId, List.of(firstSeat), null), customer("seat-buyer"))).isNotNull();

        assertThat(paymentService.pay(held.id(), buyer.ref()).success()).isTrue();
        BookingResponse paid = reservationService.getBooking(held.id(), buyer.ref());
        assertThat(paid.tickets()).hasSize(4);
        assertThat(paid.tickets()).filteredOn(t -> gaSectionId.equals(t.sectionId()) && t.seatId() == null).hasSize(3);
        assertThat(reservationService.listBookings(buyer.ref()).get(0).generalAdmission()).hasSize(1);
    }

    @Test
    void listsOnlyTheCustomersBookingsNewestFirst() {
        Long organizerId = organizerService.create(
                new CreateOrganizerRequest("History Events", "history@example.com", "+101")).id();
        HallResponse hall = hallService.create(new CreateHallRequest(
                "History Arena", "2 Main St", false, null, null, null, 10));
        Long gaSectionId = hall.sections().get(0).id();
        Long eventId = publishedEvent(organizerId, hall, "History Show", "25.00");

        CustomerId shopper = customer("history-user");
        CustomerId other = customer("other-user");

        BookingResponse first = reservationService.createBooking(gaOnly(eventId, gaSectionId, 1), shopper);
        // Only one live hold per customer is allowed, so release the first before booking again.
        reservationService.cancelBooking(first.id(), shopper.ref());
        reservationService.createBooking(gaOnly(eventId, gaSectionId, 1), other);
        BookingResponse second = reservationService.createBooking(gaOnly(eventId, gaSectionId, 2), shopper);

        List<BookingResponse> history = reservationService.listBookings(shopper.ref());

        assertThat(history).extracting(BookingResponse::id).containsExactly(second.id(), first.id());
        assertThat(history).extracting(BookingResponse::customerRef).containsOnly(shopper.ref());
        assertThat(history).extracting(BookingResponse::eventName).containsOnly("History Show");
    }

    /**
     * The seat-squatting control: one customer may only park inventory once at a time, so an
     * abuser cannot accumulate holds across events by repeating the call.
     */
    @Test
    void rejectsASecondHoldWhileTheFirstIsStillLive() {
        Long organizerId = organizerService.create(
                new CreateOrganizerRequest("Quota Events", "quota@example.com", "+102")).id();
        HallResponse hall = hallService.create(new CreateHallRequest(
                "Quota Arena", "3 Main St", false, null, null, null, 20));
        Long gaSectionId = hall.sections().get(0).id();
        Long eventId = publishedEvent(organizerId, hall, "Quota Show", "15.00");

        CustomerId squatter = customer("squatter");
        reservationService.createBooking(gaOnly(eventId, gaSectionId, 1), squatter);

        assertThatThrownBy(() -> reservationService.createBooking(gaOnly(eventId, gaSectionId, 1), squatter))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already have seats on hold");

        // A different customer is unaffected — the quota is per identity, not global.
        assertThat(reservationService.createBooking(gaOnly(eventId, gaSectionId, 1), customer("someone-else")))
                .isNotNull();
    }

    @Test
    void permanentEventCancellationReleasesPendingInventoryAndDoesNotIssueMoreTickets() {
        var org = organizerService.create(new CreateOrganizerRequest(
                "Cancellation", "cancel-show@example.com", "+124")).id();
        var hall = diningHallForEdits();
        var event = publishedEvent(org, hall, "Cancelled dinner", "50");
        var buyer = customer("dinner-cancelled");
        var other = customer("already-confirmed");
        var paid = reservationService.createBooking(new CreateBookingRequest(event,
                List.of(hall.seats().getFirst().id()), null), other);
        assertThat(paymentService.pay(paid.id(), other.ref()).success()).isTrue();
        var hold = reservationService.createBooking(new CreateBookingRequest(event,
                List.of(hall.seats().getLast().id()), null, null,
                List.of(hall.layoutObjects().getFirst().id())), buyer);
        var charge = reservationService.beginPayment(hold.id(), buyer.ref());
        eventService.updateStatus(event, EventStatus.CANCELLED);

        var released = reservationService.getBooking(hold.id(), buyer.ref());
        assertThat(released.status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(released.tables()).isEmpty();
        assertThat(released.seats()).isEmpty();
        assertThat(released.tickets()).isEmpty();
        assertThat(reservationService.getBooking(paid.id(), other.ref()).tickets()).hasSize(1);
        var result = com.eventticketing.payment.PaymentResult.ok("late-cancelled-dinner");
        reservationService.recordChargeIssued(charge.paymentId(), result.reference());
        assertThatThrownBy(() -> reservationService.applyPaymentResult(charge.paymentId(), result))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("refund");
        assertThat(reservationService.reconcile(charge.paymentId(), java.util.Optional.of(result)).refundNeeded())
                .isTrue();
        assertThat(reservationService.getBooking(hold.id(), buyer.ref()).tickets()).isEmpty();

        var nextShow = publishedEvent(org, hall, "New dinner", "40");
        assertThat(reservationService.createBooking(new CreateBookingRequest(nextShow,
                List.of(hall.seats().getLast().id()), null), buyer).status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
    }

    @Test
    void oneBuyerCannotCreateParallelHoldsAcrossDifferentEvents() throws Exception {
        var org = organizerService.create(new CreateOrganizerRequest(
                "Concurrent orders", "parallel-orders@example.com", "+123")).id();
        var hall = hallService.create(new CreateHallRequest("Concurrent orders", null, false, null, null, null, 30));
        var section = hall.sections().getFirst().id();
        var buyer = customer("same-customer-across-shows");
        var shows = List.of(publishedEvent(org, hall, "First", "10"),
                publishedEvent(org, hall, "Second", "12", Instant.now().plus(3, ChronoUnit.DAYS)),
                publishedEvent(org, hall, "Third", "15", Instant.now().plus(4, ChronoUnit.DAYS)));
        int wins = race(shows.size(), n ->
                reservationService.createBooking(gaOnly(shows.get(n), section, 1), buyer));
        assertThat(wins).isOne();
        var holds = reservationService.listBookings(buyer.ref());
        assertThat(holds).hasSize(1);
        var first = holds.getFirst();
        reservationService.cancelBooking(first.id(), buyer.ref());
        var other = shows.stream().filter(id -> !id.equals(first.eventId())).findFirst().orElseThrow();
        assertThat(reservationService.createBooking(gaOnly(other, section, 1), buyer).eventId()).isEqualTo(other);
    }

    @Test
    void deletingUnusedVenueClearsDefaultCloneAndItsOriginalTogether() {
        var room = hallService.create(new CreateHallRequest("Unused", "Amman", true, 2, 3, null, null));
        var copy = hallService.createLayout(room.id(), new CreateHallLayoutRequest("Copy", true), true);
        assertThatThrownBy(() -> hallService.deleteVenue(copy.id())).isInstanceOf(BusinessRuleException.class);
        hallService.deleteVenue(room.id());
        assertThat(jdbc.queryForObject("select count(*) from hall_layout where hall_id = ?", Integer.class, room.id())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from hall where id = ?", Integer.class, room.id())).isZero();
    }

    @Test
    void draftOnCloneProtectsEveryLayoutEvenBeforeFirstBooking() {
        var organizer = organizerService.create(new CreateOrganizerRequest("Draft", "draft-delete@example.com", "+126")).id();
        var room = hallService.create(new CreateHallRequest("Used", "Amman", true, 2, 3, null, null));
        var copy = hallService.createLayout(room.id(), new CreateHallLayoutRequest("Copy", true), true);
        var start = Instant.now().plus(4, ChronoUnit.DAYS);
        eventService.create(new CreateEventRequest("Draft", null, null, null, null, false, null,
                start, start.plus(1, ChronoUnit.HOURS), organizer, room.id(), null, 8, true, copy.id()));
        assertThatThrownBy(() -> hallService.deleteVenue(room.id())).isInstanceOf(BusinessRuleException.class);
        assertThat(hallService.layouts(room.id())).hasSize(2);
        assertThat(hallService.get(room.id()).seats()).hasSize(6);
        assertThat(hallService.get(copy.id()).seats()).hasSize(6);
    }

    @Test
    void defaultOnlyAffectsNewEventsAndClonesHaveIndependentInventory() {
        var organizer = organizerService.create(new CreateOrganizerRequest("Layouts", "plans@example.com", "+119")).id();
        var room = hallService.create(new CreateHallRequest("Shared venue", "Amman", true, 1, 2, null, null));
        Long original = room.id();
        Long first = publishedEvent(organizer, room, "Original show", "15");
        var buyer = customer("layout-buyer");
        var held = reservationService.createBooking(new CreateBookingRequest(first,
                List.of(room.seats().getFirst().id()), null), buyer);
        var cloned = hallService.createLayout(original, new CreateHallLayoutRequest("Balcony", true), true);
        assertThat(cloned.seatCount()).isEqualTo(2);
        assertThat(cloned.defaultLayout()).isTrue();
        assertThat(hallService.list()).filteredOn(h -> h.id().equals(original)).singleElement()
                .satisfies(h -> assertThat(h.defaultLayoutId()).isEqualTo(cloned.id()));
        assertThat(hallService.list()).noneMatch(h -> h.id().equals(cloned.id()));
        assertThat(hallService.layouts(cloned.id())).hasSize(2).filteredOn(l -> l.defaultLayout()).hasSize(1);
        assertThat(eventService.get(first).layoutId()).isEqualTo(original);
        assertThat(reservationService.getSeatMap(first).reservedCount()).isEqualTo(1);
        var plan = hallService.get(cloned.id());
        assertThat(plan.hallId()).isEqualTo(original);
        assertThat(plan.seats().getFirst().id()).isNotEqualTo(room.seats().getFirst().id());
        assertThat(plan.seats().getFirst().sectionId()).isEqualTo(plan.sections().getFirst().id())
                .isNotEqualTo(room.sections().getFirst().id());
        var start = Instant.now().plus(4, ChronoUnit.DAYS);
        var legacy = new CreateEventRequest("Later show", "desc", "Music", null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS), organizer, original, null);
        var second = eventService.create(legacy);
        assertThat(second.layoutId()).isEqualTo(cloned.id());
        assertThat(second.hall().id()).isEqualTo(original);
        hallService.setDefaultLayout(original);
        assertThat(eventService.update(second.id(), legacy).layoutId()).isEqualTo(cloned.id());
        eventService.setPricing(second.id(), new SetEventPricingRequest(List.of(
                new PricingItem(plan.sections().getFirst().id(), new BigDecimal("25")))));
        eventService.updateStatus(second.id(), EventStatus.PUBLISHED);
        var map = reservationService.getSeatMap(second.id());
        assertThat(map.hallId()).isEqualTo(original);
        assertThat(map.availableCount()).isEqualTo(2);
        assertThat(map.seats().getFirst().seatId()).isEqualTo(plan.seats().getFirst().id());
        assertThatThrownBy(() -> eventService.update(first, new CreateEventRequest("Changed", null, null, null,
                null, false, null, start, start.plus(1, ChronoUnit.HOURS), organizer, original, null,
                null, null, cloned.id()))).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> hallService.delete(cloned.id())).isInstanceOf(BusinessRuleException.class);
        assertThat(held.quantity()).isEqualTo(1);
    }

    @Test
    void draftWithEmptyExternalInventoryCanSwitchLayoutsWithoutChangingTicketSource() {
        var organizer = organizerService.create(new CreateOrganizerRequest(
                "Empty stock", "empty-stock@example.com", "+125")).id();
        var hall = hallService.create(new CreateHallRequest("Original", "Amman", true, 1, 2, null, null));
        var start = Instant.now().plus(4, ChronoUnit.DAYS);
        java.util.function.Function<Long, CreateEventRequest> select = layout -> new CreateEventRequest(
                "Draft", null, null, null, null, false, null, start, start.plus(1, ChronoUnit.HOURS),
                organizer, hall.id(), null, 8, true, layout);
        var id = eventService.create(select.apply(hall.id())).id();
        eventService.setPricing(id, new SetEventPricingRequest(List.of(
                new PricingItem(hall.sections().getFirst().id(), new BigDecimal("25")))));
        // Reproduce a draft whose stock was cleared while imported-ticket mode stayed enabled.
        jdbc.update("update event set external_seat_tickets = 1 where id = ?", id);
        var copy = hallService.createLayout(hall.id(), new CreateHallLayoutRequest("Copy", true), true);
        var edit = eventService.get(id).layoutEdit();
        assertThat(edit.blockReason()).isNull();
        assertThat(edit.importedTickets()).isTrue();
        var updated = eventService.update(id, select.apply(copy.id()));
        assertThat(updated.layoutId()).isEqualTo(copy.id());
        assertThat(updated.pricing()).isEmpty();
        var stock = inventory.inventory(id);
        assertThat(stock.external()).isTrue();
        assertThat(stock.assigned()).isZero();
        assertThat(stock.total()).isEqualTo(2);
    }

    @Test
    void oneImportedSeatOrTablePassLocksOnlyTheDraftLayout() throws Exception {
        var organizer = organizerService.create(new CreateOrganizerRequest(
                "Layout stock", "layout-stock@example.com", "+126")).id();
        var hall = diningHallForEdits();
        var table = hall.layoutObjects().stream().filter(t -> "A".equals(t.tableKey())).findFirst().orElseThrow();
        var copy = hallService.createLayout(hall.id(), new CreateHallLayoutRequest("Copy", true), true);
        var start = Instant.now().plus(4, ChronoUnit.DAYS);
        java.util.function.BiFunction<String, Long, CreateEventRequest> edit = (name, layout) -> new CreateEventRequest(
                name, null, null, null, null, false, null, start, start.plus(1, ChronoUnit.HOURS),
                organizer, hall.id(), null, 8, true, layout);
        for (String label : List.of("D1", "TABLE-" + table.id() + " / A")) {
            var id = eventService.create(edit.apply("Draft", hall.id())).id();
            byte[] file = workbook(new String[]{label, "LAYOUT-PASS-" + id});
            inventory.confirm(id, file, inventory.preview(id, file).previewToken(), true);
            assertThat(eventService.get(id).layoutEdit().blockReason()).contains("assigned");
            assertThat(eventService.update(id, edit.apply("Renamed", hall.id())).name()).isEqualTo("Renamed");
            assertThatThrownBy(() -> eventService.update(id, edit.apply("Changed", copy.id())))
                    .isInstanceOf(BusinessRuleException.class);
            assertThat(eventService.get(id).layoutId()).isEqualTo(hall.id());
            assertThat(inventory.inventory(id).assigned()).isEqualTo(1);
        }
    }

    @Test
    void clonedTablesStayWithTheirOwnSectionsAndScopeAndDraftChangesAreChecked() {
        var organizer = organizerService.create(new CreateOrganizerRequest("Tables", "clone@example.com", "+120")).id();
        var root = hallService.create(new CreateHallRequest("Venue", "Amman", true, null, null, null, null));
        var original = hallService.updateSeats(root.id(), new UpdateHallSeatsRequest(900, 600, List.of(),
                List.of(table("A", 180, 4, "WHOLE_TABLE", "PER_TABLE")), List.of(tableSection()), null, null, null, List.of(BookingLayouts.floor())));
        var copy = hallService.createLayout(root.id(), new CreateHallLayoutRequest("Dinner", false), true);
        var plan = hallService.get(copy.id());
        assertThat(plan.layoutObjects().getFirst().id()).isNotEqualTo(original.layoutObjects().getFirst().id());
        assertThat(plan.layoutObjects().getFirst().sectionId()).isEqualTo(plan.sections().getFirst().id());
        assertThat(copy.tableCount()).isEqualTo(1);
        var blank = hallService.createLayout(copy.id(), new CreateHallLayoutRequest("Empty plan", true), false);
        assertThat(blank.hallId()).isEqualTo(root.id());
        assertThat(blank.capacity()).isZero();
        assertThatThrownBy(() -> hallService.delete(blank.id())).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> hallService.createLayout(copy.id(), new CreateHallLayoutRequest(" dinner ", true), true))
                .isInstanceOf(BusinessRuleException.class);
        var other = hallService.create(new CreateHallRequest("Other venue", "X", true, null, null, null, null));
        var start = Instant.now().plus(4, ChronoUnit.DAYS);
        java.util.function.Function<Long, CreateEventRequest> select = layout -> new CreateEventRequest(
                "Show", null, null, null, null, false, null, start, start.plus(1, ChronoUnit.HOURS),
                organizer, root.id(), null, 8, true, layout);
        assertThatThrownBy(() -> eventService.create(select.apply(other.id()))).isInstanceOf(BusinessRuleException.class);
        var event = eventService.create(select.apply(copy.id()));
        assertThat(event.layoutId()).isEqualTo(copy.id());
        assertThat(event.hall().capacity()).isEqualTo(4);
        eventService.setPricing(event.id(), new SetEventPricingRequest(List.of(
                new PricingItem(plan.sections().getFirst().id(), new BigDecimal("25")))));
        eventService.setTables(event.id(), new SetTableOffersRequest(List.of(new SetTableOffersRequest.Item(
                plan.layoutObjects().getFirst().id(), "WHOLE_TABLE", "PER_TABLE", new BigDecimal("70")))));
        assertThat(eventService.update(event.id(), select.apply(blank.id())).pricing()).isEmpty();
        assertThat(eventService.tables(event.id())).isEmpty();
        assertThat(hallService.setDefaultLayout(copy.id()).defaultLayout()).isTrue();
        assertThat(eventService.get(event.id()).layoutId()).isEqualTo(blank.id());
    }

    @Test
    void overlappingDraftsAreAllowedButOnlyOneCanOccupyTheVenueAcrossAllLayouts() {
        var org = organizerService.create(new CreateOrganizerRequest(
                "Calendar", "calendar@example.com", "+146")).id();
        var hall = hallService.create(new CreateHallRequest("Calendar", null, true, 1, 3, null, null));
        var plan = hallService.get(hallService.createLayout(hall.id(), new CreateHallLayoutRequest("Plan B", false), true).id());
        var start = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(5, ChronoUnit.DAYS);
        var first = publishedEvent(org, hall, "First performance", "25", start);
        var second = pricedDraft(org, plan, "Alternate layout", "25", start.plusSeconds(1800));
        assertThatThrownBy(() -> eventService.updateStatus(second, EventStatus.PUBLISHED))
                .isInstanceOf(ConflictException.class).hasMessageContaining("#" + first + " ");
        assertThat(eventService.get(second).status()).isEqualTo(EventStatus.DRAFT);

        eventService.updateStatus(first, EventStatus.SOLD_OUT);
        assertThatThrownBy(() -> eventService.updateStatus(second, EventStatus.SOLD_OUT))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> eventService.updateStatus(second, EventStatus.PUBLISHED))
                .isInstanceOf(ConflictException.class);
        var other = hallService.create(new CreateHallRequest("Next door", null, true, 1, 3, null, null));
        publishedEvent(org, other, "Different venue", "30", start);
        eventService.updateStatus(first, EventStatus.CANCELLED);
        assertThat(eventService.updateStatus(second, EventStatus.PUBLISHED).status()).isEqualTo(EventStatus.PUBLISHED);
    }

    @Test
    void backToBackShowsWorkAndRejectedReschedulesLeaveTheOriginalTimesIntact() {
        var org = organizerService.create(new CreateOrganizerRequest(
                "Times", "showtimes@example.com", "+148")).id();
        var hall = hallService.create(new CreateHallRequest("Calendar times", null, true, 1, 3, null, null));
        var start = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(6, ChronoUnit.DAYS);
        var next = start.plus(2, ChronoUnit.HOURS);
        var first = publishedEvent(org, hall, "First", "20", start);
        var second = publishedEvent(org, hall, "Second", "30", next);
        java.util.function.BiFunction<Instant,Instant,CreateEventRequest> edit = (from, to) ->
                new CreateEventRequest("Rescheduled", null, null, null, null, false, null,
                        from, to, org, hall.id(), null);
        assertThatThrownBy(() -> eventService.update(second, edit.apply(start.minusSeconds(1), next.plusSeconds(1))))
                .isInstanceOf(ConflictException.class);
        assertThat(eventService.get(second).startAt()).isEqualTo(next);
        assertThat(eventService.get(second).name()).isEqualTo("Second");
        eventService.updateStatus(first, EventStatus.SOLD_OUT);
        assertThatThrownBy(() -> eventService.update(first, edit.apply(start, next.plusSeconds(1))))
                .isInstanceOf(ConflictException.class);
        assertThat(eventService.get(first).endAt()).isEqualTo(next);
        assertThat(eventService.update(first, edit.apply(start.plusSeconds(1), next)).startAt())
                .isEqualTo(start.plusSeconds(1));
        eventService.updateStatus(first, EventStatus.DRAFT);
        eventService.update(second, edit.apply(start, next));
    }

    @Test
    void concurrentPublishesForTheSameVenueHaveExactlyOneWinner() throws Exception {
        var org = organizerService.create(new CreateOrganizerRequest(
                "Race", "venue-race@example.com", "+149")).id();
        var hall = hallService.create(new CreateHallRequest("Race venue", null, true, 1, 3, null, null));
        var copy = hallService.get(hallService.createLayout(hall.id(), new CreateHallLayoutRequest("Evening", false), true).id());
        var start = Instant.now().plus(7, ChronoUnit.DAYS);
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 6; i++) {
            ids.add(pricedDraft(org, i % 2 == 0 ? hall : copy, "Show " + i, "40", start));
        }
        assertThat(race(ids.size(), i -> eventService.updateStatus(ids.get(i), EventStatus.PUBLISHED))).isOne();
        assertThat(ids.stream().map(eventService::get).filter(e -> e.status() == EventStatus.PUBLISHED)).hasSize(1);
    }

    /** An event on a single-section hall, priced and published. */
    private Long publishedEvent(Long organizerId, HallResponse hall, String name, String price) {
        return publishedEvent(organizerId, hall, name, price, Instant.now().plus(2, ChronoUnit.DAYS));
    }

    private Long publishedEvent(Long organizerId, HallResponse hall, String name, String price, Instant start) {
        Long id = pricedDraft(organizerId, hall, name, price, start);
        eventService.updateStatus(id, EventStatus.PUBLISHED);
        return id;
    }

    private Long pricedDraft(Long organizerId, HallResponse hall, String name, String price, Instant start) {
        Long eventId = eventService.create(new CreateEventRequest(
                name, "desc", "Music", null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS),
                organizerId, hall.hallId(), null, null, null, hall.id())).id();
        eventService.setPricing(eventId, new SetEventPricingRequest(List.of(
                new PricingItem(hall.sections().get(0).id(), new BigDecimal(price)))));
        return eventId;
    }

    private static CreateBookingRequest gaOnly(Long eventId, Long sectionId, int quantity) {
        return new CreateBookingRequest(eventId, null, List.of(new GeneralAdmissionSelection(sectionId, quantity)));
    }

    /** Keeps the seats and seated section of a hall as they are and adds one GA section. */
    private HallResponse addGaSection(HallResponse hall, String name, int capacity) {
        int width = hall.layoutWidth(), height = hall.layoutHeight();
        var floor = BookingLayouts.flat("floor", "Floor", width, 0, height);
        var standing = BookingLayouts.flat("standing", name, width, height + 20, height + 140);
        List<SeatEditItem> seats = hall.seats().stream()
                .map(s -> new SeatEditItem(s.id(), s.label(), s.rowLabel(), s.rowIndex(), s.seatNumber(),
                        s.layoutX(), s.layoutY(), s.rotationDegrees(), s.layoutWidth(), s.layoutHeight(),
                        s.sectionName(), "seated", null, null, null, "floor"))
                .toList();
        List<SectionItem> sections = new ArrayList<>();
        for (SectionResponse s : hall.sections()) {
            sections.add(new SectionItem(s.id(), s.name(), s.bookingMode(), s.capacity(),
                    s.shapeKind(), s.points(), null, s.color(), "seated", s.serviceFeePerTicket(), null, "floor"));
        }
        // A null fee selects the default 1 JOD per ticket. Zero explicitly waives it.
        sections.add(new SectionItem(null, name, SectionBookingMode.GENERAL_ADMISSION, capacity,
                SectionShape.RECTANGLE, List.of(), null, "#22C55E", "ga", null, null, "standing"));
        return hallService.updateSeats(hall.id(), new UpdateHallSeatsRequest(
                width, height + 140, seats, null, sections, null, null, null, List.of(floor, standing)));
    }

    private static Long sectionId(HallResponse hall, SectionBookingMode mode) {
        return hall.sections().stream().filter(s -> s.bookingMode() == mode).findFirst().orElseThrow().id();
    }

    private interface Attempt {
        void run(int n) throws Exception;
    }

    /**
     * Releases {@code threads} attempts at once and returns how many succeeded. Losing must be a
     * clean {@link ConflictException}; anything else fails the test instead of passing as a loss.
     */
    private static int race(int threads, Attempt attempt) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger success = new AtomicInteger();
        List<Throwable> unexpected = java.util.Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < threads; i++) {
            final int n = i;
            pool.submit(() -> {
                try {
                    startGate.await();
                    attempt.run(n);
                    success.incrementAndGet();
                } catch (ConflictException expected) {
                    // lost the race cleanly
                } catch (Throwable e) {
                    unexpected.add(e);
                } finally {
                    done.countDown();
                }
            });
        }
        startGate.countDown();
        done.await();
        pool.shutdown();
        assertThat(unexpected).as("losers must fail with a ConflictException only").isEmpty();
        return success.get();
    }

    /** Mirrors how TokenAuthenticator derives a stable id, so tests share one identity model. */
    private static CustomerId customer(String token) {
        return new com.eventticketing.common.security.TokenAuthenticator().authenticate("Bearer " + token);
    }
}
