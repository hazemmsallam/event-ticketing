package com.eventticketing.reservation;

import com.eventticketing.catalog.domain.*;
import com.eventticketing.catalog.dto.EventSummaryResponse;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.StandItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.eventticketing.catalog.repository.*;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.security.CustomerId;
import com.eventticketing.payment.PaymentResult;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.domain.*;
import com.eventticketing.reservation.dto.*;
import com.eventticketing.reservation.repository.*;
import com.eventticketing.reservation.service.ReservationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Business-flow tests; database atomicity and locking are covered on MySQL separately. */
class MixedBookingServiceTest {
    private static final long EVENT = 100L;
    private static final long SEATED = 10L;
    private static final long STANDING = 20L;
    private static final long VIP_STANDING = 21L;

    private final BookingRepository bookings = proxy(BookingRepository.class);
    private final BookingSeatRepository bookingSeats = proxy(BookingSeatRepository.class);
    private final PaymentRepository payments = proxy(PaymentRepository.class);
    private final EventRepository events = proxy(EventRepository.class);
    private final SeatRepository seats = proxy(SeatRepository.class);
    private final SeatTicketStockRepository stock = proxy(SeatTicketStockRepository.class);
    private final CustomerId customer = new CustomerId(UUID.randomUUID());
    private final Instant now = Instant.parse("2026-09-29T12:00:00Z");
    private final HallLayout hall = new HallLayout();
    private final Event event = new Event();
    private final Section seated = section(SEATED, "Seats", SectionBookingMode.SEATED, null);
    private final Section standing = section(STANDING, "Standing", SectionBookingMode.GENERAL_ADMISSION, 10);
    private final Section vipStanding = section(VIP_STANDING, "VIP Standing", SectionBookingMode.GENERAL_ADMISSION, 5);
    private final Map<Long, Seat> seatById = new HashMap<>();
    private ReservationService service;
    private Booking saved;
    private Payment payment;

    private static <T> T proxy(Class<T> type) {
        return mock(type, withSettings().mockMaker(org.mockito.MockMakers.PROXY));
    }

    private static Section section(long id, String name, SectionBookingMode mode, Integer capacity) {
        Section section = new Section();
        section.setId(id);
        section.setName(name);
        section.setBookingMode(mode);
        section.setCapacity(capacity);
        return section;
    }

    @BeforeEach
    void setUp() {
        hall.setId(1L);
        hall.setName("Mixed Hall");
        hall.setSeated(true);
        hall.setCapacity(25);
        hall.addSection(seated);
        hall.addSection(standing);
        hall.addSection(vipStanding);
        event.setId(EVENT);
        event.setName("Show");
        event.setLayout(hall);
        event.setStatus(EventStatus.PUBLISHED);
        event.addPricing(new EventPricing(seated, new BigDecimal("20.00")));
        event.addPricing(new EventPricing(standing, new BigDecimal("5.00")));
        event.addPricing(new EventPricing(vipStanding, new BigDecimal("12.00")));
        for (long id = 1; id <= 10; id++) {
            Seat seat = new Seat();
            seat.setId(id);
            seat.setLabel("A" + id);
            seat.setSection(seated);
            hall.addSeat(seat);
            seatById.put(id, seat);
        }
        when(events.findByIdForUpdate(EVENT)).thenReturn(Optional.of(event));
        when(events.findById(EVENT)).thenReturn(Optional.of(event));
        when(seats.findAllById(any())).thenAnswer(call -> {
            List<Seat> found = new ArrayList<>();
            for (Long id : call.<Iterable<Long>>getArgument(0)) {
                if (seatById.containsKey(id)) found.add(seatById.get(id));
            }
            return found;
        });
        when(bookings.saveAndFlush(any())).thenAnswer(call -> {
            saved = call.getArgument(0);
            saved.setId(1L);
            return saved;
        });
        when(bookings.findEventId(1L)).thenReturn(Optional.of(EVENT));
        when(bookings.findByIdForUpdate(1L)).thenAnswer(call -> Optional.ofNullable(saved));
        when(payments.findByBookingId(1L)).thenAnswer(call -> Optional.ofNullable(payment));
        when(payments.saveAndFlush(any())).thenAnswer(call -> {
            payment = call.getArgument(0);
            payment.setId(1L);
            return payment;
        });
        when(payments.findById(1L)).thenAnswer(call -> Optional.ofNullable(payment));
        when(payments.findEventId(1L)).thenReturn(Optional.of(EVENT));
        ReservationProperties properties = new ReservationProperties(Duration.ofMinutes(10), 10, Duration.ofMinutes(1));
        service = new ReservationService(bookings, bookingSeats, payments, events, seats,
                stock, properties, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static GeneralAdmissionSelection ga(long sectionId, Integer quantity) {
        return new GeneralAdmissionSelection(sectionId, quantity);
    }

    private BookingResponse book(List<Long> seatIds, GeneralAdmissionSelection... generalAdmission) {
        return service.createBooking(new CreateBookingRequest(EVENT, seatIds, List.of(generalAdmission)), customer);
    }

    private void inventory(Long... ids) {
        for (var seat : seatById.values()) {
            seat.setRowIndex(1);
            seat.setSeatNumber(seat.getId().intValue());
            seat.setLayoutX(seat.getSeatNumber() * 20);
            seat.setLayoutY(50);
            seat.setLayoutWidth(18);
        }
        when(seats.findByLayoutIdOrderByRowIndexAscSeatNumberAsc(hall.getId()))
                .thenReturn(Arrays.stream(ids).map(seatById::get).toList());
    }

    private BookingResponse auto(int count) {
        return service.createBooking(new CreateBookingRequest(EVENT, null, null,
                List.of(new CreateBookingRequest.SeatedSection(SEATED, count))), customer);
    }

    private Seat place(long id, int row, int number, int x) {
        var seat = seatById.get(id);
        seat.setRowIndex(row);
        seat.setRowLabel(row == 1 ? "A" : "B");
        seat.setSeatNumber(number);
        seat.setLabel(seat.getRowLabel() + number);
        seat.setLayoutX(x);
        seat.setLayoutY(row * 30);
        seat.setLayoutHeight(18);
        return seat;
    }

    @Test
    void verticalTicketNumbersStayTogetherInsteadOfCrossingAnAisle() {
        inventory(1L, 2L, 3L, 4L, 5L, 6L);
        place(1L, 1, 1, 20);
        place(2L, 1, 2, 40);
        place(3L, 1, 3, 80); // Double the normal pitch despite consecutive numbers.
        place(4L, 2, 1, 20);
        place(5L, 2, 4, 40);
        place(6L, 2, 7, 60);

        var held = auto(3);
        assertThat(held.seats()).extracting(BookingSeatResponse::label)
                .containsExactlyInAnyOrder("B1", "B4", "B7");
        assertThat(saved.heldSeats()).extracting(line -> line.getSeat().getId())
                .containsExactlyInAnyOrder(4L, 5L, 6L);
    }

    @Test
    void sharedStandKeepsPricesAndPhysicalNeighboursThroughSeatSwapAndPayment() {
        var premium = section(30L, "Premium", SectionBookingMode.SEATED, null);
        hall.addSection(premium);
        event.addPricing(new EventPricing(premium, new BigDecimal("45.00")));
        hall.setStands(List.of(new StandItem("rear", "Rear", List.of(
                new PointItem(0, 0), new PointItem(140, 0),
                new PointItem(140, 100), new PointItem(0, 100)),
                new SectionTiering("TIERED", "INDOOR", 0, 8, 4, null))));
        inventory(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
        // A: regular, premium, regular, premium, regular. Only B1 and B2 form a regular pair.
        for (int i = 0; i < 10; i++) {
            int column = 1 + i % 5;
            var seat = place(i + 1L, 1 + i / 5, column, column * 20);
            seat.setAssignmentBlock(1);
            seat.setAssignmentPosition(column);
            if (i < 5 ? column % 2 == 0 : column > 2) seat.setSection(premium);
            seat.getSection().setSurface(hall.surface("rear"));
        }
        var flat = service.getSeatMap(EVENT);
        event.setSeatMap3d(true);
        var live = service.getSeatMap(EVENT);
        assertThat(live.seats()).isEqualTo(flat.seats());
        assertThat(live.sections()).filteredOn(s -> s.bookingMode() == SectionBookingMode.SEATED)
                .extracting(SectionAvailabilityResponse::id, SectionAvailabilityResponse::available)
                .containsExactlyInAnyOrder(tuple(SEATED, 5L), tuple(premium.getId(), 5L));
        assertThatThrownBy(() -> auto(6)).isInstanceOf(ConflictException.class);
        var held = auto(2);
        assertThat(held.seats()).extracting(BookingSeatResponse::seatId).containsExactlyInAnyOrder(6L, 7L);
        assertThat(held.totalAmount()).isEqualByComparingTo("42");

        var edited = service.changeSeats(held.id(), customer.ref(), List.of(2L, 6L));
        assertThat(edited.expiresAt()).isEqualTo(held.expiresAt());
        assertThat(edited.totalAmount()).isEqualByComparingTo("67");
        assertThat(service.beginPayment(held.id(), customer.ref()).amount()).isEqualByComparingTo("67");
        service.applyPaymentResult(1L, PaymentResult.ok("paid"));
        assertThat(saved.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(saved.getTickets()).extracting(Ticket::getSeatId, Ticket::getSectionId)
                .containsExactlyInAnyOrder(tuple(2L, premium.getId()), tuple(6L, SEATED));
    }

    @Test
    void unstockedChairStillSeparatesNearbyChairsInThePhysicalRow() {
        inventory(1L, 2L, 3L, 4L, 5L);
        place(1L, 1, 1, 20);
        place(2L, 1, 2, 40).setLayoutWidth(8); // Without this slot the 30px gap could look adjacent.
        place(3L, 1, 3, 50);
        place(4L, 2, 1, 20);
        place(5L, 2, 4, 40);
        event.setExternalSeatTickets(true);
        var ids = Set.of(1L, 3L, 4L, 5L);
        when(stock.assignedSeatIds(EVENT)).thenReturn(ids);
        when(stock.findByEventIdAndSeatIdIn(eq(EVENT), anySet())).thenAnswer(call ->
                ids.stream().filter(call.<Set<Long>>getArgument(1)::contains)
                        .map(id -> new SeatTicketStock(EVENT, id, "T-" + id, "B-" + id)).toList());

        assertThat(auto(2).seats()).extracting(BookingSeatResponse::seatId).containsExactlyInAnyOrder(4L, 5L);
        verify(stock).findByEventIdAndSeatIdIn(EVENT, Set.of(4L, 5L));
    }

    @Test
    void liveHoldBreaksTheManualOrderEvenWhenTicketNumbersSuggestAnotherRun() {
        inventory(1L, 2L, 3L, 4L, 5L);
        // Manual path A1 → A3 → A4 → A2 (held) → A5.
        int[] positions = {1, 4, 2, 3, 5};
        for (int i = 0; i < positions.length; i++) {
            var seat = place(i + 1L, 1, i + 1, (i + 1) * 20);
            seat.setAssignmentBlock(1);
            seat.setAssignmentPosition(positions[i]);
        }
        var other = new Booking();
        other.setExpiresAt(now.plusSeconds(60));
        var taken = new BookingSeat();
        taken.setSeat(seatById.get(2L));
        taken.setStatus(BookingSeatStatus.HELD);
        other.addBookingSeat(taken);
        when(bookingSeats.findActiveForEvent(eq(EVENT), any())).thenReturn(List.of(taken));

        assertThat(auto(3).seats()).extracting(BookingSeatResponse::seatId)
                .containsExactlyInAnyOrder(1L, 3L, 4L);
    }

    private void externalStock() {
        event.setExternalSeatTickets(true);
        inventory(1L, 2L, 3L);
        var available = List.of(new SeatTicketStock(EVENT, 2L, "000200", "CODE-2"),
                new SeatTicketStock(EVENT, 3L, "000300", "000300"));
        when(stock.assignedSeatIds(EVENT)).thenReturn(Set.of(2L,3L));
        when(stock.findByEventIdAndSeatIdIn(eq(EVENT), any())).thenAnswer(call ->
                available.stream().filter(t -> call.<Set<Long>>getArgument(1).contains(t.getSeatId())).toList());
    }

    @Test
    void unstockedSeatsAreUnavailableToAutoExplicitAndEditWithoutInflatingSales() {
        externalStock();
        var map = service.getSeatMap(EVENT);
        assertThat(map.availableCount()).isEqualTo(2);
        assertThat(map.missingTicketCount()).isEqualTo(1);
        assertThat(map.reservedCount() + map.bookedCount()).isZero();
        assertThat(map.seats().getFirst().ticketMissing()).isTrue();
        assertThat(map.seats().getFirst().status()).isNotEqualTo(SeatAvailabilityStatus.AVAILABLE);
        assertThat(map.sections().getFirst().available()).isEqualTo(2);
        assertThatThrownBy(() -> auto(3)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> book(List.of(1L))).isInstanceOf(ConflictException.class);
        var held = auto(2);
        assertThat(held.tickets()).isEmpty();
        assertThat(held.seats()).extracting(BookingSeatResponse::seatId).containsExactlyInAnyOrder(2L,3L);
        assertThatThrownBy(() -> service.changeSeats(held.id(),customer.ref(),List.of(1L)))
                .isInstanceOf(ConflictException.class);
        assertThat(saved.heldSeats()).hasSize(2);
    }

    @Test
    void paymentUsesFinalSeatsOriginalCodeExactlyOnceAndKeepsGaGenerated() {
        externalStock();
        var held = book(List.of(3L), ga(STANDING,1));
        var edited = service.changeSeats(held.id(), customer.ref(), List.of(2L));
        assertThat(edited.tickets()).isEmpty();
        service.beginPayment(held.id(), customer.ref());
        service.applyPaymentResult(1L, PaymentResult.ok("receipt"));
        service.applyPaymentResult(1L, PaymentResult.ok("receipt"));
        var tickets = BookingResponse.from(saved).tickets();
        assertThat(tickets).hasSize(2);
        assertThat(tickets.getFirst().seatId()).isEqualTo(2);
        assertThat(tickets.getFirst().ticketNumber()).isEqualTo("000200");
        assertThat(tickets.getFirst().barcode()).isEqualTo("CODE-2");
        assertThat(tickets.getLast().sectionId()).isEqualTo(STANDING);
        assertThat(tickets.getLast().ticketNumber()).startsWith("TKT-");
        assertThat(tickets.getLast().barcode()).isNull();
    }

    @Test
    void missingExternalTicketPreventsStartingPayment() {
        externalStock();
        var held = book(List.of(2L));
        when(stock.findByEventIdAndSeatIdIn(eq(EVENT), anySet())).thenReturn(List.of());
        assertThatThrownBy(() -> service.beginPayment(held.id(),customer.ref())).isInstanceOf(ConflictException.class);
        verify(payments,never()).saveAndFlush(any());
    }

    @Test
    void cancellationReleasesSeatWithoutConsumingExternalStock() {
        externalStock();
        var held = book(List.of(3L));
        service.cancelBooking(held.id(), customer.ref());
        assertThat(saved.getTickets()).isEmpty();
        book(List.of(3L));
        service.beginPayment(1L,customer.ref());
        service.applyPaymentResult(1L,PaymentResult.ok("paid"));
        assertThat(saved.getTickets()).extracting(Ticket::getTicketNumber).containsExactly("000300");
    }

    @Test
    void sameNameSectionsUseIdsForSeatMapAssignmentAndRepricing() {
        var second = section(900L, seated.getName(), SectionBookingMode.SEATED, null);
        hall.addSection(second);
        event.addPricing(new EventPricing(second, new BigDecimal("45.00")));
        seatById.get(2L).setSection(second);
        inventory(1L, 2L);
        var map = service.getSeatMap(EVENT);
        assertThat(map.seats().getFirst().price()).isEqualByComparingTo("20");
        assertThat(map.seats().getLast().price()).isEqualByComparingTo("45");
        var held = service.createBooking(new CreateBookingRequest(EVENT, null, null,
                List.of(new CreateBookingRequest.SeatedSection(second.getId(), 1))), customer);
        assertThat(held.seats().getFirst().seatId()).isEqualTo(2L);
        assertThat(held.seats().getFirst().sectionId()).isEqualTo(second.getId());
        assertThat(held.totalAmount()).isEqualByComparingTo("46");
        var swapped = service.changeItems(held.id(), customer.ref(), List.of(1L), null);
        assertThat(swapped.seats().getFirst().sectionId()).isEqualTo(SEATED);
        assertThat(swapped.totalAmount()).isEqualByComparingTo("21");
    }

    @Test
    void mapUsesTheEventDisplaySettingWithoutChangingInventory() {
        inventory(1L, 2L, 3L);
        var json = new ObjectMapper().findAndRegisterModules();
        var flat = service.getSeatMap(EVENT);
        assertThat(flat.seatMap3d()).isFalse();
        assertThat(flat.venueStyle()).isNull();
        for (boolean switchable : List.of(false, true)) {
            event.setAllowViewSwitch(switchable);
            for (boolean three : List.of(false, true)) {
                event.setSeatMap3d(three);
                var map = service.getSeatMap(EVENT);
                String mode = three ? "3D" : "2D";
                for (var dto : List.of(map, map.withoutSeats(), EventSummaryResponse.from(event))) {
                    var body = json.valueToTree(dto);
                    assertThat(body.path("viewerUrl").asText()).isEqualTo("/viewer/v1/index.html");
                    assertThat(body.path("viewerVersion").asInt()).isOne();
                    assertThat(body.at("/viewerConfig/defaultMode").asText()).isEqualTo(mode);
                    assertThat(body.at("/viewerConfig/modes")).isEqualTo(
                            json.valueToTree(switchable ? List.of("2D", "3D") : List.of(mode)));
                }
                assertThat(map.seats()).isEqualTo(flat.seats());
            }
        }
        event.setAllowViewSwitch(false);
        hall.setVenueStyle("NIGHT-SILVER");
        event.setSeatMap3d(true);
        var perspective = service.getSeatMap(EVENT);
        assertThat(perspective.venueStyle()).isEqualTo("NIGHT-SILVER");
        assertThat(perspective.seatMap3d()).isTrue();
        for (var dto : List.of(perspective, EventSummaryResponse.from(event))) {
            var body = json.valueToTree(dto);
            assertThat(body.path("viewerUrl").asText()).isEqualTo("/viewer/v1/index.html");
            assertThat(body.path("viewerVersion").asInt()).isOne();
        }
        assertThat(perspective.seats()).isEqualTo(flat.seats());
    }

    @Test
    void onlyLive3dGetsOneTierOverlayForExplicitSeatedSectionsById() {
        inventory(1L, 2L);
        event.setSeatMap3d(true);
        var gate = new LayoutObject();
        gate.setId(88L);
        gate.setObjectType(LayoutObjectType.GATE);
        hall.addLayoutObject(gate);
        var legacy = service.getSeatMap(EVENT);
        assertThat(legacy.layoutObjects()).hasSize(1);

        var other = section(30L, seated.getName(), SectionBookingMode.SEATED, null);
        hall.addSection(other);
        other.setTiering(new SectionTiering("FLAT", null, null, null, null, null));
        seated.setTiering(new SectionTiering("TIERED", "OUTDOOR", 180, 7, 3, Map.of("2", 18)));
        var live = service.getSeatMap(EVENT);
        assertThat(live.seats()).isEqualTo(legacy.seats());
        assertThat(live.availableCount()).isEqualTo(legacy.availableCount());
        assertThat(hall.getLayoutObjects()).containsExactly(gate);

        var objects = new ObjectMapper().valueToTree(live).path("layoutObjects");
        assertThat(objects.size()).isEqualTo(2);
        assertThat(objects.get(0).path("objectType").asText()).isEqualTo("GATE");
        var overlay = objects.get(1);
        assertThat(overlay.path("objectType").asText()).isEqualTo("SEATING_TIERS");
        assertThat(overlay.path("layoutWidth").asInt(-1)).isZero();
        assertThat(overlay.path("layoutDepth").asInt(-1)).isZero();
        assertThat(overlay.hasNonNull("label")).isFalse();
        var settings = overlay.path("viewerData").path("sections");
        assertThat(settings.size()).isEqualTo(2);
        assertThat(settings.at("/section:10/setting").asText()).isEqualTo("OUTDOOR");
        assertThat(settings.at("/section:10/heights/2").asInt()).isEqualTo(18);
        assertThat(settings.at("/section:30/mode").asText()).isEqualTo("FLAT");

        event.setSeatMap3d(false);
        assertThat(service.getSeatMap(EVENT).layoutObjects()).isEqualTo(legacy.layoutObjects());
    }

    @Test
    void limitCanExceedTenAndAppliesToChangesAndAutomaticHolds() {
        inventory(1L, 2L, 3L);
        event.setMaxTicketsPerBooking(12);
        assertThat(service.getSeatMap(EVENT).maxTicketsPerBooking()).isEqualTo(12);
        var response = service.createBooking(new CreateBookingRequest(EVENT, null,
                List.of(ga(STANDING, 10)), List.of(new CreateBookingRequest.SeatedSection(SEATED, 2))), customer);
        assertThat(response.quantity()).isEqualTo(12);
        assertThatThrownBy(() -> service.changeSeats(response.id(), customer.ref(), List.of(1L, 2L, 3L)))
                .isInstanceOf(BusinessRuleException.class);
        event.setMaxTicketsPerBooking(1);
        assertThatThrownBy(() -> auto(2)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void skipsTakenSeatsAndSwapsOnSameDeadline() {
        inventory(1L, 2L, 3L, 4L, 5L, 6L);
        var taken = new BookingSeat();
        taken.setSeat(seatById.get(2L));
        taken.setStatus(BookingSeatStatus.BOOKED);
        when(bookingSeats.findActiveForEvent(eq(EVENT), any())).thenReturn(List.of(taken));
        var held = auto(4);
        assertThat(held.seats()).extracting(BookingSeatResponse::seatId).containsExactlyInAnyOrder(3L,4L,5L,6L);
        var changed = service.changeSeats(held.id(), customer.ref(), List.of(1L,4L,5L,6L));
        assertThat(changed.id()).isEqualTo(held.id());
        assertThat(changed.expiresAt()).isEqualTo(held.expiresAt());
        assertThat(changed.seats()).extracting(BookingSeatResponse::seatId).containsExactlyInAnyOrder(1L,4L,5L,6L);
    }

    @Test
    void takesNearestRemainingSeatWhenNoRunIsLargeEnough() {
        inventory(1L, 4L, 5L, 7L);
        assertThat(auto(3).seats()).extracting(BookingSeatResponse::seatId).containsExactlyInAnyOrder(4L,5L,7L);
    }

    @Test
    void neverBorrowsFromOtherSectionsOrPartiallyHolds() {
        inventory(1L, 2L, 3L);
        var other = section(99L, "Other", SectionBookingMode.SEATED, null);
        hall.addSection(other);
        event.addPricing(new EventPricing(other, BigDecimal.TEN));
        seatById.get(3L).setSection(other);
        assertThatThrownBy(() -> auto(3)).isInstanceOf(ConflictException.class);
        assertThat(saved).isNull();
        var held = service.createBooking(new CreateBookingRequest(EVENT, null, null, List.of(
                new CreateBookingRequest.SeatedSection(SEATED, 2),
                new CreateBookingRequest.SeatedSection(99L, 1))), customer);
        assertThat(held.seats()).extracting(BookingSeatResponse::sectionId)
                .containsExactlyInAnyOrder(SEATED, SEATED, 99L);
    }

    /** Two seats (2 x 20) + 3 standing (3 x 5) + 1 VIP standing (1 x 12) = 67.00 before fees, 6 tickets. */
    private BookingResponse mixed() {
        return book(List.of(1L, 2L), ga(STANDING, 3), ga(VIP_STANDING, 1));
    }

    private GeneralAdmissionResponse line(BookingResponse response, long sectionId) {
        return response.generalAdmission().stream()
                .filter(l -> l.sectionId() == sectionId).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------ create

    @Test
    void mixedOrderHasOneLinePerGaSectionAndOneCombinedTotal() {
        BookingResponse response = mixed();
        assertThat(response.quantity()).isEqualTo(6);
        assertThat(response.totalAmount()).isEqualByComparingTo("73.00");
        assertThat(response.seats()).hasSize(2);
        assertThat(response.generalAdmission()).hasSize(2);
        assertThat(line(response, STANDING).quantity()).isEqualTo(3);
        assertThat(line(response, STANDING).totalAmount()).isEqualByComparingTo("15.00");
        assertThat(line(response, VIP_STANDING).unitPrice()).isEqualByComparingTo("12.00");
        assertThat(response.tickets()).isEmpty();
    }

    @Test
    void addsOneServiceFeePerSeatWhenSectionHasNoFee() {
        event.getPricing().getFirst().setPrice(new BigDecimal("100.00"));
        BookingResponse response = book(List.of(1L, 2L));
        assertThat(response.serviceFee()).isEqualByComparingTo("2.00");
        assertThat(response.totalAmount()).isEqualByComparingTo("202.00");
    }

    @Test
    void keepsTheHeldFeeWhenSectionFeeChanges() {
        seated.setServiceFeePerTicket(new BigDecimal("2.50"));
        BookingResponse held = book(List.of(1L));
        assertThat(held.serviceFee()).isEqualByComparingTo("2.50");
        seated.setServiceFeePerTicket(BigDecimal.ONE);
        BookingResponse edited = service.changeSeats(1L, customer.ref(), List.of(1L, 2L));
        assertThat(edited.serviceFee()).isEqualByComparingTo("3.50");
        assertThat(edited.totalAmount()).isEqualByComparingTo("43.50");
    }

    @Test
    void seatOnlyOrderHasNoGaLines() {
        BookingResponse response = book(List.of(1L));
        assertThat(response.quantity()).isEqualTo(1);
        assertThat(response.totalAmount()).isEqualByComparingTo("21.00");
        assertThat(response.generalAdmission()).isEmpty();
    }

    @Test
    void gaOnlyOrderMayUseSeveralSections() {
        BookingResponse response = book(null, ga(STANDING, 2), ga(VIP_STANDING, 2));
        assertThat(response.quantity()).isEqualTo(4);
        assertThat(response.seats()).isEmpty();
        assertThat(response.totalAmount()).isEqualByComparingTo("38.00");
    }

    static Stream<CreateBookingRequest> invalidRequests() {
        return Stream.of(
                // more than 10 tickets in total, counting seats and GA together
                new CreateBookingRequest(EVENT, List.of(1L), List.of(ga(STANDING, 5), ga(VIP_STANDING, 5))),
                new CreateBookingRequest(EVENT, List.of(1L), List.of(ga(STANDING, null))),
                new CreateBookingRequest(EVENT, List.of(1L), List.of(ga(STANDING, 0))),
                new CreateBookingRequest(EVENT, List.of(1L), List.of(ga(STANDING, -1))),
                new CreateBookingRequest(EVENT, List.of(1L), Collections.singletonList(null)),
                new CreateBookingRequest(EVENT, List.of(1L), List.of(new GeneralAdmissionSelection(null, 1))),
                new CreateBookingRequest(EVENT, List.of(1L, 1L), List.of()),
                new CreateBookingRequest(EVENT, null, null),
                new CreateBookingRequest(EVENT, List.of(), List.of()),
                // a seated section cannot be bought by quantity
                new CreateBookingRequest(EVENT, List.of(1L), List.of(ga(SEATED, 1))),
                // the same GA section twice
                new CreateBookingRequest(EVENT, null, List.of(ga(STANDING, 1), ga(STANDING, 2))),
                // a section of another hall
                new CreateBookingRequest(EVENT, null, List.of(ga(999L, 1))));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void invalidOrAmbiguousInputIsRejected(CreateBookingRequest request) {
        assertThatThrownBy(() -> service.createBooking(request, customer))
                .isInstanceOf(BusinessRuleException.class);
        verify(bookings, never()).saveAndFlush(any());
    }

    @Test
    void endTimeIsExclusiveAndShortensTheLastHold() {
        event.setStartAt(now.minusSeconds(1800));
        event.setEndAt(now.plusSeconds(30));
        mixed();
        assertThat(saved.getExpiresAt()).isEqualTo(event.getEndAt());
        event.setEndAt(now);
        assertThatThrownBy(() -> service.beginPayment(1L, customer.ref()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("ended");
        assertThat(payment).isNull();
    }

    @Test
    void aPublishedEventClosesAtTheExactEndInstantEvenForGeneralAdmission() {
        event.setEndAt(now);
        hall.setSeated(false);
        assertThatThrownBy(() -> book(List.of(), ga(STANDING, 1)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("ended");
        assertThat(service.getAvailability(EVENT).available()).isZero();
        verify(bookings, never()).saveAndFlush(any());
    }

    @Test
    void unpublishedEventIsRejected() {
        event.setStatus(EventStatus.DRAFT);
        assertThatThrownBy(this::mixed).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void fullGaSectionRejectsTheEntireSelection() {
        when(bookings.sumConfirmedQuantityBySection(EVENT, VIP_STANDING)).thenReturn(4L);
        when(bookings.sumReservedQuantityBySection(EVENT, VIP_STANDING, now)).thenReturn(1L);
        assertThatThrownBy(this::mixed).isInstanceOf(ConflictException.class)
                .hasMessageContaining("VIP Standing");
        verify(bookings, never()).saveAndFlush(any());
    }

    @Test
    void gaCapacityIsCountedPerEventAndSection() {
        mixed();
        verify(bookings).sumConfirmedQuantityBySection(EVENT, STANDING);
        verify(bookings).sumReservedQuantityBySection(EVENT, VIP_STANDING, now);
    }

    @Test
    void occupiedSeatRejectsTheEntireSelection() {
        BookingSeat taken = new BookingSeat();
        Booking other = new Booking();
        other.setId(55L);
        taken.setBooking(other);
        taken.setSeat(seatById.get(1L));
        when(bookingSeats.findForSeats(eq(EVENT), any(), any())).thenReturn(List.of(taken));
        assertThatThrownBy(this::mixed).isInstanceOf(ConflictException.class).hasMessageContaining("A1");
        verify(bookings, never()).saveAndFlush(any());
    }

    // ------------------------------------------------------------------ edit

    @Test
    void editCanIncreaseRemoveAndAddGaSectionsAndSwapSeats() {
        mixed();
        Instant expiresAt = saved.getExpiresAt();
        // A later price change must not reprice the line that is kept.
        event.getPricing().get(1).setPrice(new BigDecimal("99.00"));

        BookingResponse response = service.changeItems(1L, customer.ref(), List.of(3L), List.of(ga(STANDING, 5)));

        assertThat(response.seats()).extracting(BookingSeatResponse::seatId).containsExactly(3L);
        assertThat(response.generalAdmission()).hasSize(1);
        assertThat(line(response, STANDING).quantity()).isEqualTo(5);
        assertThat(line(response, STANDING).unitPrice()).isEqualByComparingTo("5.00");
        assertThat(response.quantity()).isEqualTo(6);
        assertThat(response.totalAmount()).isEqualByComparingTo("51.00");
        assertThat(response.expiresAt()).isEqualTo(expiresAt);
        assertThat(saved.getBookingSeats()).filteredOn(bs -> bs.getStatus() == BookingSeatStatus.RELEASED)
                .extracting(bs -> bs.getSeat().getId()).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void editCanRemoveEveryGaTicketOrEverySeat() {
        mixed();
        BookingResponse seatsOnly = service.changeItems(1L, customer.ref(), List.of(1L), null);
        assertThat(seatsOnly.generalAdmission()).isEmpty();
        assertThat(seatsOnly.totalAmount()).isEqualByComparingTo("21.00");

        BookingResponse gaOnly = service.changeItems(1L, customer.ref(), List.of(), List.of(ga(VIP_STANDING, 2)));
        assertThat(gaOnly.seats()).isEmpty();
        assertThat(gaOnly.totalAmount()).isEqualByComparingTo("26.00");
    }

    @Test
    void editGivesBackItsOwnHeldTicketsWhenCheckingCapacity() {
        mixed();
        // VIP has 5; this booking holds 1 of the 4 reserved. Going from 1 to 2 fits exactly.
        when(bookings.sumReservedQuantityBySection(EVENT, VIP_STANDING, now)).thenReturn(4L);
        BookingResponse response = service.changeItems(1L, customer.ref(), List.of(1L, 2L),
                List.of(ga(STANDING, 3), ga(VIP_STANDING, 2)));
        assertThat(line(response, VIP_STANDING).quantity()).isEqualTo(2);
    }

    @Test
    void editBeyondSectionCapacityChangesNothing() {
        mixed();
        when(bookings.sumReservedQuantityBySection(EVENT, VIP_STANDING, now)).thenReturn(5L);
        assertThatThrownBy(() -> service.changeItems(1L, customer.ref(), List.of(3L),
                List.of(ga(STANDING, 3), ga(VIP_STANDING, 2)))).isInstanceOf(ConflictException.class);
        assertThat(saved.heldSeats()).extracting(bs -> bs.getSeat().getId()).containsExactly(1L, 2L);
        assertThat(saved.generalAdmissionQuantity()).isEqualTo(4);
        assertThat(saved.getTotalAmount()).isEqualByComparingTo("73.00");
    }

    @Test
    void editIncludesGaTicketsInTheLimit() {
        mixed();
        assertThatThrownBy(() -> service.changeItems(1L, customer.ref(),
                List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L), List.of(ga(STANDING, 3), ga(VIP_STANDING, 1))))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void seatOnlyEditKeepsGaTickets() {
        mixed();
        BookingResponse response = service.changeSeats(1L, customer.ref(), List.of(3L));
        assertThat(response.generalAdmission()).hasSize(2);
        assertThat(response.quantity()).isEqualTo(5);
        assertThat(response.totalAmount()).isEqualByComparingTo("52.00");
    }

    @Test
    void pendingPaymentBlocksEdits() {
        mixed();
        service.beginPayment(1L, customer.ref());
        assertThatThrownBy(() -> service.changeItems(1L, customer.ref(), List.of(3L), null))
                .isInstanceOf(ConflictException.class);
        assertThat(saved.getTotalAmount()).isEqualByComparingTo("73.00");
    }

    // ------------------------------------------------------------------ pay, cancel, expire

    @Test
    void paymentIssuesEveryTicketExactlyOnce() {
        mixed();
        assertThat(service.beginPayment(1L, customer.ref()).amount()).isEqualByComparingTo("73.00");
        service.applyPaymentResult(1L, PaymentResult.ok("charge-1"));
        service.applyPaymentResult(1L, PaymentResult.ok("charge-1"));
        assertThat(saved.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(saved.getTickets()).hasSize(6);
        assertThat(saved.getTickets()).filteredOn(t -> t.getSeatId() != null).hasSize(2);
        assertThat(saved.getTickets()).filteredOn(t -> Objects.equals(t.getSectionId(), STANDING)).hasSize(3);
        assertThat(saved.getTickets()).filteredOn(t -> Objects.equals(t.getSectionId(), VIP_STANDING)).hasSize(1);
        assertThat(saved.getTickets()).extracting(Ticket::getTicketNumber).doesNotHaveDuplicates();
    }

    @Test
    void reconciliationAlsoIssuesEveryTicket() {
        mixed();
        service.beginPayment(1L, customer.ref());
        service.reconcile(1L, Optional.of(PaymentResult.ok("charge-1")));
        assertThat(saved.getTickets()).hasSize(6);
    }

    @Test
    void aCancelledEventRejectsPaymentBeforeAnyCharge() {
        mixed();
        event.setStatus(EventStatus.CANCELLED);
        assertThatThrownBy(() -> service.beginPayment(1L, customer.ref()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("cancelled");
        assertThat(payment).isNull();
        assertThat(saved.getTickets()).isEmpty();
    }

    @Test
    void eventCancelledDuringChargeCannotIssueTickets() {
        mixed();
        service.beginPayment(1L, customer.ref());
        event.setStatus(EventStatus.CANCELLED);
        assertThatThrownBy(() -> service.applyPaymentResult(1L, PaymentResult.ok("cancelled-charge")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("refund");
        assertThat(saved.getTickets()).isEmpty();
    }

    @Test
    void reconciliationRefundsSuccessfulChargeForCancelledEvent() {
        mixed();
        service.beginPayment(1L, customer.ref());
        event.setStatus(EventStatus.CANCELLED);
        var decision = service.reconcile(1L, Optional.of(PaymentResult.ok("cancelled-charge")));
        assertThat(decision.refundNeeded()).isTrue();
        assertThat(decision.reference()).isEqualTo("cancelled-charge");
        assertThat(saved.getTickets()).isEmpty();
    }

    @Test
    void mismatchedChargeCannotConfirmTheOrder() {
        mixed();
        service.beginPayment(1L, customer.ref());
        payment.setAmount(BigDecimal.ONE);
        assertThatThrownBy(() -> service.applyPaymentResult(1L, PaymentResult.ok("bad-charge")))
                .isInstanceOf(ConflictException.class);
        assertThat(saved.getTickets()).isEmpty();
        assertThat(saved.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
    }

    @Test
    void cancellationDuringPaymentCannotReleaseInventory() {
        mixed();
        service.beginPayment(1L, customer.ref());
        assertThatThrownBy(() -> service.cancelBooking(1L, customer.ref()))
                .isInstanceOf(ConflictException.class);
        assertThat(saved.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(saved.heldSeats()).isNotEmpty();
    }

    @Test
    void lateCancellationReturnsExpiredAndReleasesInventory() {
        mixed();
        saved.setExpiresAt(now.minusSeconds(1));
        assertThat(service.cancelBooking(1L, customer.ref()).status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(saved.heldSeats()).isEmpty();
    }

    @Test
    void cancellationReleasesSeatsAndKeepsGaHistory() {
        mixed();
        service.cancelBooking(1L, customer.ref());
        assertThat(saved.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(saved.getBookingSeats()).allSatisfy(line ->
                assertThat(line.getStatus()).isEqualTo(BookingSeatStatus.RELEASED));
        assertThat(saved.generalAdmissionQuantity()).isEqualTo(4);
    }

    @Test
    void readingALapsedHoldMarksTheWholeOrderExpiredAndReleasesSeats() {
        mixed();
        saved.setExpiresAt(now.minusSeconds(1));
        when(bookings.findById(1L)).thenAnswer(call -> Optional.ofNullable(saved));
        assertThat(service.getBooking(1L, customer.ref()).status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(saved.getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(saved.getBookingSeats()).allSatisfy(line ->
                assertThat(line.getStatus()).isEqualTo(BookingSeatStatus.RELEASED));
    }
}
