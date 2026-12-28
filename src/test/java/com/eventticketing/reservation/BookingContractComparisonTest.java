package com.eventticketing.reservation;

import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.eventticketing.catalog.dto.*;
import com.eventticketing.catalog.service.EventService;
import com.eventticketing.catalog.service.HallService;
import com.eventticketing.catalog.service.OrganizerService;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.security.CustomerId;
import com.eventticketing.reservation.dto.BookingResponse;
import com.eventticketing.reservation.dto.CreateBookingRequest;
import com.eventticketing.reservation.dto.GeneralAdmissionSelection;
import com.eventticketing.reservation.service.PaymentService;
import com.eventticketing.reservation.service.ReservationService;
import com.eventticketing.support.TestDatabase;
import com.eventticketing.web.mobile.EventBrowseController;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs unchanged before and after the refactor. A fresh MySQL schema keeps generated IDs comparable. */
@SpringBootTest
class BookingContractComparisonTest {
    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired OrganizerService organizers;
    @Autowired HallService hallService;
    @Autowired EventService events;
    @Autowired EventBrowseController browse;
    @Autowired ReservationService bookings;
    @Autowired PaymentService payments;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test
    void comparePublicBookingAndAvailabilityContracts() throws Exception {
        var out = json.createObjectNode();
        var buyer = new CustomerId(UUID.fromString("42788fa7-8e10-4611-827f-c382793aa995"));
        Long organizer = organizers.create(new CreateOrganizerRequest(
                "Contract Events", "contract@example.com", "+102")).id();
        var hall = fixtureHall("Three seats", 3, 1000);
        Long event = publish(organizer, hall);
        var ids = hall.seats().stream().map(s -> s.id()).sorted().toList();
        capture(out, "available", event);
        jdbc.update("insert into event_seat_block(event_id, seat_id) values (?, ?)", event, ids.getFirst());
        capture(out, "oneBlocked", event);
        assertThat(browse.seatMap(event, true).availableCount()).isEqualTo(2);
        assertThatThrownBy(() -> bookings.createBooking(
                new CreateBookingRequest(event, List.of(ids.getFirst()), null), buyer))
                .isInstanceOf(ConflictException.class);
        jdbc.update("delete from event_seat_block where event_id = ? and seat_id = ?", event, ids.getFirst());
        capture(out, "reopened", event);
        var first = bookings.createBooking(new CreateBookingRequest(event, ids, null), buyer);
        order(out, "threeHeld", first);
        capture(out, "held", event);
        assertThat(payments.pay(first.id(), buyer.ref()).success()).isTrue();
        var paid = bookings.getBooking(first.id(), buyer.ref());
        assertThat(paid.tickets()).hasSize(3);
        order(out, "threePaid", paid);
        capture(out, "soldOut", event);

        var mixed = addGaSection(fixtureHall("Mixed hall", 2, 2000), "Standing", 3);
        Long show = publish(organizer, mixed);
        Long ga = sectionId(mixed, SectionBookingMode.GENERAL_ADMISSION);
        var held = bookings.createBooking(new CreateBookingRequest(show, List.of(mixed.seats().getFirst().id()),
                List.of(new GeneralAdmissionSelection(ga, 2))), buyer);
        order(out, "mixedHeld", held);
        capture(out, "mixedInitial", show);
        var deadline = bookings.getBooking(held.id(), buyer.ref()).expiresAt();
        var edited = bookings.changeItems(held.id(), buyer.ref(), List.of(mixed.seats().getLast().id()),
                List.of(new GeneralAdmissionSelection(ga, 3)));
        assertThat(edited.expiresAt()).isEqualTo(deadline);
        assertThat(edited.totalAmount()).isEqualByComparingTo("64.00");
        order(out, "mixedEdited", edited);
        capture(out, "mixedChanged", show);
        assertThat(payments.pay(held.id(), buyer.ref()).success()).isTrue();
        var finalOrder = bookings.getBooking(held.id(), buyer.ref());
        assertThat(finalOrder.tickets()).hasSize(4);
        assertThat(finalOrder.tickets()).filteredOn(t -> ga.equals(t.sectionId())).hasSize(3);
        order(out, "mixedPaid", finalOrder);
        capture(out, "mixedFinal", show);

        Path target = Path.of("target/contract-comparison.json");
        Files.createDirectories(target.getParent());
        json.writerWithDefaultPrettyPrinter().writeValue(target.toFile(), out);
    }

    // Hibernate may insert a newly generated row in any order. Pin IDs on the
    // empty test fixture before creating an event so comparisons include exact
    // seat and ticket identities across independent MySQL test databases.
    private HallResponse fixtureHall(String name, int size, int offset) {
        var hall = hallService.create(new CreateHallRequest(name, "Amman", true, 1, size, null, null));
        assertThat(jdbc.update("update seat set id = ? + seat_number where layout_id = ?", offset, hall.id()))
                .isEqualTo(size);
        return hallService.get(hall.id());
    }

    private Long publish(Long organizer, HallResponse hall) {
        Instant start = Instant.now().plus(2, ChronoUnit.DAYS);
        var event = events.create(new CreateEventRequest(hall.name(), "desc", "Music", null, null,
                false, null, start, start.plus(2, ChronoUnit.HOURS), organizer, hall.id(), null)).id();
        events.setPricing(event, new SetEventPricingRequest(hall.sections().stream()
                .map(s -> new PricingItem(s.id(), new BigDecimal(
                        s.bookingMode() == SectionBookingMode.SEATED ? "30.00" : "10.00"))).toList()));
        events.updateStatus(event, EventStatus.PUBLISHED);
        return event;
    }

    private void capture(ObjectNode out, String stage, Long event) {
        var full = browse.seatMap(event, true);
        var summary = browse.seatMap(event, false);
        assertThat(summary).isEqualTo(full.withoutSeats());
        var snapshot = out.putObject(stage);
        snapshot.set("summary", json.valueToTree(summary));
        snapshot.set("seats", json.valueToTree(full.seats()));
        // Preserve the old count as evidence when the old build ignores a blocked seat.
        snapshot.set("eventPricing", json.valueToTree(events.get(event).pricing()));
    }

    private void order(ObjectNode out, String stage, BookingResponse response) {
        ObjectNode snapshot = json.valueToTree(response);
        snapshot.remove(List.of("eventStartAt", "eventEndAt", "createdAt", "expiresAt", "confirmedAt", "paymentRef"));
        snapshot.put("hasPaymentReference", response.paymentRef() != null);
        out.set(stage, snapshot);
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

}
