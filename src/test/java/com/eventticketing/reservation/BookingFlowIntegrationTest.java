package com.eventticketing.reservation;

import com.eventticketing.catalog.domain.*;
import com.eventticketing.catalog.dto.*;
import com.eventticketing.catalog.service.EventService;
import com.eventticketing.catalog.service.HallService;
import com.eventticketing.catalog.service.OrganizerService;
import com.eventticketing.reservation.domain.BookingStatus;
import com.eventticketing.reservation.dto.BookingResponse;
import com.eventticketing.reservation.dto.TicketResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.eventticketing.support.TestDatabase;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class BookingFlowIntegrationTest {

    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OrganizerService organizers;
    @Autowired HallService halls;
    @Autowired EventService events;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired com.eventticketing.reservation.service.ReservationService reservations;

    private final String buyer = "Bearer " + UUID.randomUUID();

    @Test
    void oneTerraceSellsIndependentAdmissionZonesThroughHoldEditCancelAndPayment() throws Exception {
        var organizer = organizers.create(new CreateOrganizerRequest("Theatre", UUID.randomUUID() + "@example.com", null));
        var venue = halls.create(new CreateHallRequest("Upper tier", "X", true, null, null, null, null));
        var surface = new StandItem("upper", "Upper", band(0, 3),
                new SectionTiering("TIERED", "INDOOR", 0, 10, 20, null), SurfaceType.TIERED, 5);
        var zones = new ArrayList<SectionItem>();
        for (int i = 0; i < 3; i++) {
            zones.add(new SectionItem(null, i == 1 ? "Centre" : "Side", SectionBookingMode.GENERAL_ADMISSION,
                    i + 1, SectionShape.POLYGON, band(i, i+1), null, "#22C55E", "ga" + i, BigDecimal.ZERO, null, "upper"));
        }
        var hall = halls.updateSeats(venue.id(), new UpdateHallSeatsRequest(900, 600, List.of(), List.of(),
                zones, null, null, null, List.of(surface)));
        assertThat(hall.capacity()).isEqualTo(6);
        var zoneIds = hall.sections().stream().sorted(java.util.Comparator.comparingInt(SectionResponse::capacity))
                .map(SectionResponse::id).toList();
        var start = Instant.now().plus(2, ChronoUnit.DAYS);
        var event = events.create(new CreateEventRequest("GA", null, null, null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS), organizer.id(), hall.id(), null, 5, true)).id();
        events.setPricing(event, new SetEventPricingRequest(List.of(
                new PricingItem(zoneIds.get(0), BigDecimal.valueOf(15)),
                new PricingItem(zoneIds.get(1), BigDecimal.valueOf(20)),
                new PricingItem(zoneIds.get(2), BigDecimal.valueOf(15)))));
        events.updateStatus(event, EventStatus.PUBLISHED);
        var map = reservations.getSeatMap(event);
        assertThat(map.seats()).isEmpty();
        assertThat(map.sections()).hasSize(3);
        var tiers = (SeatMapObject.SeatingTiers) map.layoutObjects().getFirst();
        assertThat(tiers.viewerData().stands()).singleElement().satisfies(view -> {
            assertThat(view.admissionSectionIds()).containsExactlyInAnyOrderElementsOf(zoneIds);
            assertThat(view.steps()).isEqualTo(5);
            assertThat(view.points()).isEqualTo(surface.points());
        });
        assertThat(tiers.viewerData().sections()).hasSize(3);
        var left = Map.of("sectionId", zoneIds.get(0), "quantity", 1);
        var centre = Map.of("sectionId", zoneIds.get(1), "quantity", 2);
        var right = Map.of("sectionId", zoneIds.get(2), "quantity", 1);
        var original = booking(post("/api/bookings").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("eventId", event, "generalAdmission", List.of(left, centre)))),
                status().isCreated());
        assertThat(original.totalAmount()).isEqualByComparingTo("55");
        assertThat(reservations.getSeatMap(event).sections()).filteredOn(s -> s.available() > 0)
                .singleElement().satisfies(s -> assertThat(s.id()).isEqualTo(zoneIds.get(2)));
        var rival = "Bearer " + UUID.randomUUID();
        mvc.perform(post("/api/bookings").header("Authorization", rival).contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("eventId", event, "generalAdmission", List.of(left)))))
                .andExpect(status().isConflict());
        var path = "/api/bookings/" + original.id();
        var savedExpiry = booking(get(path), status().isOk()).expiresAt();
        var edited = booking(put(path + "/items").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("generalAdmission", List.of(centre, right)))), status().isOk());
        assertThat(edited.expiresAt()).isEqualTo(savedExpiry);
        var released = mvc.perform(post("/api/bookings").header("Authorization", rival).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("eventId", event, "generalAdmission", List.of(left)))))
                .andExpect(status().isCreated()).andReturn();
        long rivalBooking = json.readTree(released.getResponse().getContentAsByteArray()).get("id").asLong();
        mvc.perform(delete("/api/bookings/" + rivalBooking).header("Authorization", rival)).andExpect(status().isOk());
        asBuyer(post(path + "/payment")).andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        assertThat(booking(get(path), status().isOk()).tickets()).extracting(TicketResponse::sectionId)
                .containsExactlyInAnyOrder(zoneIds.get(1), zoneIds.get(1), zoneIds.get(2));
        assertThat(reservations.getSeatMap(event).sections()).filteredOn(s -> s.id().equals(zoneIds.get(0)))
                .singleElement().satisfies(s -> assertThat(s.available()).isOne());
    }

    private static List<PointItem> band(int from, int to) {
        int left = 100 + from * 200, right = 100 + to * 200;
        return List.of(new PointItem(left, 120), new PointItem(right, 120),
                new PointItem(right, 320), new PointItem(left, 320));
    }

    // Move the event clock boundary without sleeping or changing the hold's own timestamp.
    private void endNow(Long eventId) {
        assertThat(jdbc.update("""
                update event set start_at = utc_timestamp(6) - interval 1 hour,
                                 end_at = utc_timestamp(6) - interval 1 second
                where id = ?
                """, eventId)).isOne();
    }

    @Test
    void endedPublishedEventCannotSellSeatsTablesOrStandingPlacesEvenByDirectId() throws Exception {
        var show = publishShow();
        endNow(show.event());
        for (var selection : List.of(
                Map.of("seatIds", List.of(show.singles().getFirst())),
                Map.of("tableIds", List.of(show.table())),
                Map.of("seatedSections", List.of(Map.of("sectionId", show.dining(), "quantity", 1))),
                Map.of("generalAdmission", List.of(Map.of("sectionId", show.standing(), "quantity", 1))))) {
            var body = new java.util.HashMap<String, Object>(selection);
            body.put("eventId", show.event());
            asBuyer(post("/api/bookings").contentType(APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.message").value(
                            org.hamcrest.Matchers.containsString("ended")));
        }
        assertThat(events.listAvailable()).extracting(EventSummaryResponse::id).doesNotContain(show.event());
        assertThat(events.listAll()).extracting(EventSummaryResponse::id).contains(show.event());
        assertThat(events.get(show.event()).pricing()).allMatch(p -> p.available() == 0);
        var map = reservations.getSeatMap(show.event());
        assertThat(map.availableCount()).isZero();
        assertThat(map.sections()).allMatch(s -> s.available() == 0);
        assertThat(map.seats()).noneMatch(s -> s.status().name().equals("AVAILABLE"));
        assertThat(map.tables()).singleElement().satisfies(t -> assertThat(t.status().name()).isNotEqualTo("AVAILABLE"));
        var report = reservations.getOccupancyAt(show.event(), Instant.now());
        assertThat(report.availableCount()).isEqualTo(5);
        assertThat(report.reservedCount()).isZero();
    }

    @Test
    void reschedulingCanShortenButNeverExtendAPendingHold() throws Exception {
        var show = publishShow();
        var original = events.get(show.event());
        var hold = booking(post("/api/bookings").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("eventId", show.event(), "tableIds", List.of(show.table())))),
                status().isCreated());
        var earlier = Instant.now().plusSeconds(45).truncatedTo(ChronoUnit.SECONDS);
        assertThat(hold.expiresAt()).isAfter(earlier);
        for (Instant end : List.of(earlier, original.endAt())) {
            events.update(show.event(), new CreateEventRequest(original.name(), null, null, null, null,
                    false, null, end.minusSeconds(3600), end, original.organizer().id(), original.hall().id(),
                    null, 5, null, original.layoutId()));
            var pending = booking(get("/api/bookings/" + hold.id()), status().isOk());
            assertThat(pending.expiresAt()).isEqualTo(earlier);
            assertThat(pending.eventEndAt()).isEqualTo(end);
        }
    }

    @Test
    void eventEndingDuringCheckoutBlocksEditsAndPaymentButNotAnotherShow() throws Exception {
        var show = publishShow();
        var request = Map.of("eventId", show.event(), "tableIds", List.of(show.table()));
        var hold = booking(post("/api/bookings").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(request)), status().isCreated());
        endNow(show.event());
        String path = "/api/bookings/" + hold.id();
        asBuyer(edit(path, show.singles(), List.of(), show.standing(), 1)).andExpect(status().isUnprocessableEntity());
        asBuyer(post(path + "/payment")).andExpect(status().isUnprocessableEntity());
        var open = publishShow();
        asBuyer(post("/api/bookings").contentType(APPLICATION_JSON).content(json.writeValueAsBytes(
                Map.of("eventId", open.event(), "tableIds", List.of(open.table()))))).andExpect(status().isCreated());
        var expired = booking(get(path), status().isOk());
        assertThat(expired.status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(expired.tickets()).isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void mixedHoldSurvivesRejectedEditsAndIssuesOnlyTheFinalSelection(boolean tiered) throws Exception {
        var show = publishShow(tiered);
        var tables = List.of(show.table());
        var selection = Map.of("eventId", show.event(), "tableIds", tables,
                "seatedSections", List.of(Map.of("sectionId", show.dining(), "quantity", 1)),
                "generalAdmission", List.of(Map.of("sectionId", show.standing(), "quantity", 1)));
        var created = booking(post("/api/bookings").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(selection)), status().isCreated());
        String path = "/api/bookings/" + created.id();
        var original = booking(get(path), status().isOk());
        assertThat(original.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(original.quantity()).isEqualTo(4);
        assertThat(original.totalAmount()).isEqualByComparingTo("115");
        assertThat(original.tables()).singleElement().satisfies(table -> {
            assertThat(table.tableId()).isEqualTo(show.table());
            assertThat(table.seatIds()).containsExactlyInAnyOrderElementsOf(show.members());
        });
        assertThat(original.seats()).hasSize(1);
        var assigned = original.seats().getFirst().seatId();
        assertThat(show.singles()).contains(assigned);
        var free = show.singles().stream().filter(id -> !id.equals(assigned)).toList();
        var taken = free.getFirst();
        var replacement = free.getLast();
        mvc.perform(post("/api/bookings").header("Authorization", "Bearer " + UUID.randomUUID())
                .contentType(APPLICATION_JSON).content(json.writeValueAsBytes(Map.of(
                        "eventId", show.event(), "seatIds", List.of(taken))))).andExpect(status().isCreated());

        // The limit is five guests, including both places on the group pass.
        asBuyer(edit(path, List.of(assigned, replacement), tables, show.standing(), 2))
                .andExpect(status().isUnprocessableEntity());
        asBuyer(edit(path, List.of(show.members().getFirst()), List.of(), show.standing(), 1))
                .andExpect(status().isUnprocessableEntity());
        asBuyer(edit(path, List.of(taken), List.of(), show.standing(), 1)).andExpect(status().isConflict());
        asBuyer(edit(path, List.of(replacement), List.of(), show.standing(), 3)).andExpect(status().isConflict());
        assertThat(booking(get(path), status().isOk())).isEqualTo(original);

        // Swap the individual seat, drop the table and take the last GA place.
        var swap = booking(edit(path, List.of(replacement), List.of(), show.standing(), 2), status().isOk());
        assertThat(swap.tables()).isEmpty();
        assertThat(swap.seats()).extracting(s -> s.seatId()).containsExactly(replacement);
        assertThat(swap.generalAdmission().getFirst().quantity()).isEqualTo(2);
        assertThat(swap.totalAmount()).isEqualByComparingTo("39");
        assertThat(swap.expiresAt()).isEqualTo(original.expiresAt());

        var restored = booking(edit(path, List.of(replacement), tables, show.standing(), 2), status().isOk());
        assertThat(restored.quantity()).isEqualTo(5);
        assertThat(restored.serviceFee()).isEqualByComparingTo("6");
        assertThat(restored.totalAmount()).isEqualByComparingTo("121");
        assertThat(restored.expiresAt()).isEqualTo(original.expiresAt());
        assertThat(restored.tickets()).isEmpty();

        asBuyer(post(path + "/payment")).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true)).andExpect(jsonPath("$.status").value("CONFIRMED"));
        var paid = booking(get(path), status().isOk());
        assertThat(paid.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(paid.totalAmount()).isEqualByComparingTo(restored.totalAmount());
        assertThat(paid.tickets()).hasSize(4).extracting(TicketResponse::ticketNumber).doesNotHaveDuplicates();
        assertThat(paid.tickets()).filteredOn(t -> show.table().equals(t.tableId())).singleElement().satisfies(t -> {
            assertThat(t.guestCount()).isEqualTo(2);
            assertThat(t.seatId()).isNull();
        });
        assertThat(paid.tickets()).filteredOn(t -> t.seatId() != null)
                .extracting(TicketResponse::seatId).containsExactly(replacement);
        assertThat(paid.tickets()).filteredOn(t -> show.standing().equals(t.sectionId())).hasSize(2);
        asBuyer(edit(path, List.of(assigned), List.of(), show.standing(), 1))
                .andExpect(status().isUnprocessableEntity());
    }

    private MockHttpServletRequestBuilder edit(String path, List<Long> seats, List<Long> tables,
                                               Long standing, int quantity) throws Exception {
        return put(path + "/items").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("seatIds", seats, "tableIds", tables,
                        "generalAdmission", List.of(Map.of("sectionId", standing, "quantity", quantity)))));
    }

    private ResultActions asBuyer(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", buyer));
    }

    private BookingResponse booking(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        var result = asBuyer(request).andExpect(expected).andReturn();
        return json.readValue(result.getResponse().getContentAsByteArray(), BookingResponse.class);
    }

    private record Show(Long event, Long dining, Long standing, Long table, List<Long> members, List<Long> singles) {}

    private Show publishShow() {
        return publishShow(false);
    }

    private Show publishShow(boolean tiered) {
        var organizer = organizers.create(new CreateOrganizerRequest("Dining", UUID.randomUUID() + "@example.com", null));
        var venue = halls.create(new CreateHallRequest("Dinner hall", "X", true, null, null, null, null));
        var seats = new ArrayList<SeatEditItem>();
        for (int i = 1; i <= 5; i++) {
            seats.add(new SeatEditItem(null, "D" + i, "D", 1, i, 130 + 70 * i, 255, 0, 20, 20,
                    "Dining", "dining", null, null, i <= 2 ? "A" : null, "floor"));
        }
        var table = new LayoutObjectItem(null, LayoutObjectType.TABLE, TableShape.RECTANGLE, "A",
                180, 175, 0, 0, 120, 60, 30, "A", "dining", 2, "WHOLE_TABLE", "PER_TABLE");
        var dining = new SectionItem(null, "Dining", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE,
                List.of(new PointItem(100, 100), new PointItem(600, 100), new PointItem(600, 350), new PointItem(100, 350)),
                null, "#224466", "dining", BigDecimal.valueOf(2), null, "floor");
        var ga = new SectionItem(null, "Standing", SectionBookingMode.GENERAL_ADMISSION, 2,
                SectionShape.RECTANGLE, List.of(), null, "#22C55E", "ga", BigDecimal.ONE, null, "standing");
        var hall = halls.updateSeats(venue.id(), new UpdateHallSeatsRequest(900, 600, seats,
                List.of(table), List.of(dining, ga), null, null, null, List.of(BookingLayouts.floor(), BookingLayouts.standingArea(tiered))));
        var tableId = hall.layoutObjects().getFirst().id();
        var diningId = hall.seats().getFirst().sectionId();
        var standingId = hall.sections().stream().filter(s -> s.bookingMode() == SectionBookingMode.GENERAL_ADMISSION)
                .findFirst().orElseThrow().id();
        var start = Instant.now().plus(2, ChronoUnit.DAYS);
        var event = events.create(new CreateEventRequest("Dinner", null, null, null, null, false, null,
                start, start.plus(2, ChronoUnit.HOURS), organizer.id(), hall.id(), null, 5, null)).id();
        events.setPricing(event, new SetEventPricingRequest(List.of(
                new PricingItem(diningId, BigDecimal.valueOf(25)), new PricingItem(standingId, BigDecimal.valueOf(5)))));
        events.setTables(event, new SetTableOffersRequest(List.of(
                new SetTableOffersRequest.Item(tableId, "WHOLE_TABLE", "PER_TABLE", BigDecimal.valueOf(80)))));
        events.updateStatus(event, EventStatus.PUBLISHED);
        return new Show(event, diningId, standingId, tableId,
                hall.seats().stream().filter(s -> s.tableKey() != null).map(SeatResponse::id).toList(),
                hall.seats().stream().filter(s -> s.tableKey() == null).map(SeatResponse::id).toList());
    }
}
