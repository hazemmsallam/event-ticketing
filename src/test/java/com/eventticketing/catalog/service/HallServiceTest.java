package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.catalog.domain.EventTableOverride;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.catalog.domain.Section;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.eventticketing.catalog.domain.TableShape;
import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.LayoutObjectItem;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.SeatLayoutItem;
import com.eventticketing.catalog.dto.SeatMapObject;
import com.eventticketing.catalog.dto.SectionItem;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.dto.UpdateHallRequest;
import com.eventticketing.catalog.dto.UpdateSeatLayoutRequest;
import com.eventticketing.catalog.repository.EventPricingRepository;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import com.eventticketing.reservation.repository.SeatTicketStockRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HallServiceTest {
    private final HallLayoutRepository halls = proxy(HallLayoutRepository.class);
    private final EntityManager entityManager = proxy(EntityManager.class);
    private final BookingSeatRepository bookedSeats = proxy(BookingSeatRepository.class);
    private final BookingRepository bookings = proxy(BookingRepository.class);
    private final SeatTicketStockRepository stock = proxy(SeatTicketStockRepository.class);
    private final EventRepository events = proxy(EventRepository.class);
    private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    private final HallService service = new HallService(halls, proxy(EventPricingRepository.class), events,
            new com.eventticketing.reservation.service.LayoutSalesAdapter(bookings, bookedSeats, stock,
                    new com.eventticketing.reservation.config.ReservationProperties(null, 10, null)), clock);

    private static <T> T proxy(Class<T> type) {
        return mock(type, withSettings().mockMaker(MockMakers.PROXY));
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
        for (String code : List.of("STANDARD", "CUSTOM", "ROMAN_THEATRE")) {
            var template = new com.eventticketing.catalog.domain.ArchitectureTemplate();
            ReflectionTestUtils.setField(template, "code", code);
            ReflectionTestUtils.setField(template, "rendererKey", "standard");
            ReflectionTestUtils.setField(template, "rendererVersion", 1);
            template.setEnabled(true);
            if (!code.equals("ROMAN_THEATRE")) template.getHallTypes().add(HallType.REGULAR);
            if (!code.equals("STANDARD")) template.getHallTypes().add(HallType.AMPHITHEATER);
            when(halls.lockTemplate(code)).thenReturn(Optional.of(template));
        }
        when(halls.save(any(HallLayout.class))).thenAnswer(call -> {
            HallLayout hall = call.getArgument(0);
            hall.setId(1L);
            for (int i = 0; i < hall.getSections().size(); i++) hall.getSections().get(i).setId(10L + i);
            for (int i = 0; i < hall.getSeats().size(); i++) hall.getSeats().get(i).setId(20L + i);
            when(halls.findByIdForUpdate(1L)).thenReturn(Optional.of(hall));
            when(halls.findById(1L)).thenReturn(Optional.of(hall));
            return hall;
        });
    }

    @Test
    void typeIsSharedByAllLayoutsAndOldClientsCannotAccidentallyResetIt() {
        var original = service.create(new CreateHallRequest("Theatre", null, true, 1, 2, null, null,
                HallType.AMPHITHEATER));
        assertThat(original.hallType()).isEqualTo(HallType.AMPHITHEATER);
        assertThat(original.architectureTemplate()).isEqualTo("CUSTOM");
        HallLayout root = halls.findById(original.id()).orElseThrow();
        HallLayout extra = new HallLayout();
        extra.setId(2L);
        extra.setVenue(root.venue());
        root.setDefaultLayout(extra);
        when(halls.findVenueId(2L)).thenReturn(Optional.of(original.id()));
        when(halls.findVenues()).thenReturn(List.of(root));
        service.update(extra.getId(), new UpdateHallRequest("Renamed", "Amman"));
        assertThat(HallResponse.from(extra).hallType()).isEqualTo(HallType.AMPHITHEATER);
        assertThat(service.list().getFirst().hallType()).isEqualTo(HallType.AMPHITHEATER);
        service.update(extra.getId(), new UpdateHallRequest("Renamed", "Amman", HallType.REGULAR));
        assertThat(extra.getHallType()).isEqualTo(HallType.REGULAR);
        assertThat(root.getHallType()).isEqualTo(HallType.REGULAR);
        assertThat(root.getDefaultLayout()).isSameAs(extra);
        assertThat(HallResponse.from(root).seats()).isEqualTo(original.seats());
    }

    @Test
    void seatedHallWithoutGridStartsEmptyAndCanSaveItsRoomSize() {
        var created = service.create(new CreateHallRequest("Studio", null, true, null, null, null, null));
        assertThat(created.hallType()).isEqualTo(HallType.REGULAR);
        assertThat(created.seated()).isTrue();
        assertThat(created.capacity()).isZero();
        assertThat(created.seats()).isEmpty();
        assertThat(created.sections()).isEmpty();
        assertThat(created.layoutObjects()).isEmpty();

        var emptyLayout = new UpdateHallSeatsRequest(1440, 930, List.of(), List.of(), List.of());
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(emptyLayout)).isEmpty();
            assertThat(factory.getValidator().validate(
                    new UpdateHallSeatsRequest(1440, 930, null, List.of(), List.of()))).isNotEmpty();
        }
        service.updateSeats(created.id(), emptyLayout);
        verify(entityManager).flush();
        var saved = service.get(created.id());
        assertThat(saved.layoutWidth()).isEqualTo(1440);
        assertThat(saved.layoutHeight()).isEqualTo(930);
        assertThat(service.surfaces(created.id())).isEmpty();
        assertThat(saved.stands()).isEmpty();
        assertThat(saved.capacity()).isZero();
        assertThat(saved.sections()).isEmpty();
        assertThat(saved.seats()).isEmpty();
    }

    @Test
    void capacityOnlySectionHasExplicitGeometryWithoutBecomingSeated() {
        var ga = service.create(new CreateHallRequest("Standing", null, false, null, null, null, 300));
        var floor = service.surfaces(ga.id()).getFirst();
        assertThat(ga.seated()).isFalse();
        assertThat(ga.seats()).isEmpty();
        assertThat(ga.stands()).isEmpty();
        assertThat(floor.points()).containsExactly(new PointItem(0, 0), new PointItem(1384, 0),
                new PointItem(1384, 850), new PointItem(0, 850));
        assertThat(ga.sections()).singleElement().satisfies(s -> {
            assertThat(s.points()).isEqualTo(floor.points());
            assertThat(s.bookingMode()).isEqualTo(SectionBookingMode.GENERAL_ADMISSION);
            assertThat(s.capacity()).isEqualTo(300);
            assertThat(s.surfaceKey()).isNull();
        });
        var hall = service.getEntity(ga.id());
        hall.resizeCanvas(940, 690);
        assertThat(hall.getSections().getFirst().getPoints()).isEqualTo(hall.surface("@floor").getPoints());
        hall.getSections().getFirst().setPoints(strip(110, 210));
        hall.resizeCanvas(1200, 700);
        assertThat(hall.getSections().getFirst().getPoints()).isEqualTo(strip(110, 210));
    }

    @Test
    void generatedSeatsStayInTheirDefaultSectionAndEmptyReplacementCannotEraseThem() {
        var grid = service.create(new CreateHallRequest("Theatre", null, true, 2, 3, null, null));
        assertThat(grid.capacity()).isEqualTo(6);
        assertThat(grid.sections()).hasSize(1);
        var section = grid.sections().getFirst();
        assertThat(section.points()).isEqualTo(service.surfaces(grid.id()).getFirst().points());
        assertThat(section.points().get(2)).isEqualTo(new PointItem(grid.layoutWidth(), grid.layoutHeight()));
        assertThat(section.bookingMode()).isEqualTo(SectionBookingMode.SEATED);
        assertThat(grid.seats()).hasSize(6).allSatisfy(seat -> assertThat(seat.sectionId()).isEqualTo(section.id()));

        var emptyLayout = new UpdateHallSeatsRequest(1440, 930, List.of(), List.of(), List.of());
        assertThatThrownBy(() -> service.updateSeats(grid.id(), emptyLayout)).isInstanceOf(BusinessRuleException.class);
        assertThat(service.get(grid.id()).seats()).isEqualTo(grid.seats());
        assertThat(service.get(grid.id()).sections()).isEqualTo(grid.sections());
    }

    @Test
    void seatResponsesFollowTheLinkedSectionEvenWithAStaleLayoutName() {
        var grid = service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        HallLayout hall = halls.findById(grid.id()).orElseThrow();
        var section = hall.getSections().getFirst();
        section.setName("Balcony");
        var saved = service.updateLayout(grid.id(), new UpdateSeatLayoutRequest(800, 600,
                List.of(new SeatLayoutItem(20L, 100, 100, 0, 12, 10, "Main Section"))));
        assertThat(saved.seats().getFirst().sectionName()).isEqualTo("Balcony");
        assertThat(saved.seats().getFirst().sectionId()).isEqualTo(section.getId());
        assertThat(hall.getSeats().getFirst().getDraftSectionName()).isNull();
        section.setName("Upper balcony");
        assertThat(service.get(grid.id()).seats().getFirst().sectionName()).isEqualTo("Upper balcony");
    }

    @Test
    void unassignedDraftSeatCannotBeSavedAndAssignmentClearsDraftName() {
        var grid = service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        HallLayout hall = halls.findById(grid.id()).orElseThrow();
        var seat = hall.getSeats().getFirst();
        seat.setSection(null);
        var draft = new SeatEditItem(20L, "A1", "A", 1, 1, 100, 100, 0, 12, 10, "  East  ");
        assertThatThrownBy(() -> service.updateSeats(grid.id(), new UpdateHallSeatsRequest(800, 600, List.of(draft), null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Choose a section");
        seat.setSection(hall.getSections().getFirst());
        assertThat(seat.getDraftSectionName()).isNull();
        assertThat(service.get(grid.id()).seats().getFirst().sectionName()).isEqualTo("Main Section");
        seat.setSection(null);
        assertThat(service.get(grid.id()).seats().getFirst().sectionName()).isNull();
    }

    private static SeatEditItem assignment(long id, int number, Integer block, Integer position) {
        return new SeatEditItem(id, "A" + number, "A", 1, number, 90 + number * 20, 100,
                0, 12, 10, "Main Section", null, block, position);
    }

    private static final StandItem REAR = new StandItem("rear", "Rear stand", List.of(
            new PointItem(80, 80), new PointItem(200, 80),
            new PointItem(200, 140), new PointItem(80, 140)),
            new SectionTiering("TIERED", "INDOOR", 0, 8, 12, null));

    private static final List<SectionItem> FARES = List.of(
            new SectionItem(10L, "Regular", SectionBookingMode.SEATED, null, null, List.of(),
                    null, "#334455", "regular", null),
            new SectionItem(11L, "VIP", SectionBookingMode.SEATED, null, null, List.of(),
                    null, "#771122", "vip", null));

    private void createStandGrid() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 3, null, null));
        var vip = new Section();
        vip.setId(11L);
        vip.setName("VIP");
        vip.setBookingMode(SectionBookingMode.SEATED);
        service.getEntity(1L).addSection(vip);
    }

    private static SeatEditItem standSeat(int number, boolean vip, String standKey, int x) {
        return new SeatEditItem(19L + number, "A" + number, "A", 1, number, x, 100,
                0, 12, 10, vip ? "VIP" : "Regular", vip ? "vip" : "regular", 1, number, null, standKey);
    }

    private static UpdateHallSeatsRequest splitStand(SeatEditItem first, List<StandItem> stands) {
        return new UpdateHallSeatsRequest(800, 600, List.of(first,
                standSeat(2, true, "rear", 130), standSeat(3, false, "rear", 150)),
                List.of(), FARES, null, null, null, stands);
    }

    @Test
    void oneStandCanContainMultipleFaresAndLegacyEditsKeepPhysicalMembership() {
        createStandGrid();
        var saved = service.updateSeats(1L, splitStand(standSeat(1, false, "rear", 110), List.of(REAR)));
        assertThat(saved.capacity()).isEqualTo(3);
        assertThat(saved.stands()).containsExactly(REAR);
        assertThat(service.getEntity(1L).getSurfaces()).hasSize(1);
        assertThat(saved.sections()).allSatisfy(s -> {
            assertThat(s.points()).isEmpty();
            assertThat(s.tiering()).isNull();
        });
        assertThat(saved.seats()).extracting(s -> s.sectionId()).containsExactly(10L, 11L, 10L);
        assertThat(saved.seats()).extracting(s -> s.standKey()).containsOnly("rear");

        var legacy = new UpdateHallSeatsRequest(800, 600, List.of(
                standSeat(1, false, null, 110), standSeat(2, true, null, 130),
                standSeat(3, false, null, 150)), List.of(), FARES);
        var kept = service.updateSeats(1L, legacy);
        assertThat(kept.stands()).isEqualTo(saved.stands());
        assertThat(kept.seats()).isEqualTo(saved.seats());
    }

    @Test
    void legacyRaisedSectionBecomesOnePhysicalStandAndSurvivesAnEditorRoundTrip() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 3, null, null));
        var section = new SectionItem(10L, "Regular", SectionBookingMode.SEATED, null, SectionShape.POLYGON,
                REAR.points(), null, "#334455", "regular", null, REAR.tiering());
        var legacy = new UpdateHallSeatsRequest(800, 600, List.of(
                standSeat(1, false, null, 110), standSeat(2, false, null, 130),
                standSeat(3, false, null, 150)), List.of(), List.of(section));
        var saved = service.updateSeats(1L, legacy);
        var key = saved.sections().getFirst().surfaceKey();
        assertThat(key).isNotBlank();
        assertThat(saved.stands()).containsExactly(new StandItem(key, "Regular", REAR.points(),
                REAR.tiering(), REAR.type(), 1));
        assertThat(saved.sections().getFirst().points()).isEqualTo(REAR.points());
        assertThat(saved.seats()).extracting(s -> s.id()).containsExactly(20L, 21L, 22L);
        assertThat(saved.seats()).extracting(s -> s.sectionId()).containsOnly(10L);
        assertThat(saved.seats()).extracting(s -> s.standKey()).containsOnly(key);
        var hall = service.getEntity(1L);
        assertThat(hall.getSections().getFirst().getTiering()).isNull();
        assertThat(service.updateSeats(1L, legacy)).isEqualTo(saved);
        var flat = new SectionTiering("FLAT", null, null, null, null, null);
        var fare = new SectionItem(10L, "Regular", SectionBookingMode.SEATED, null, SectionShape.POLYGON,
                List.of(), null, "#334455", "regular", null, flat, key);
        var echoed = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(
                standSeat(1, false, key, 110), standSeat(2, false, key, 130), standSeat(3, false, key, 150)),
                List.of(), List.of(fare), null, null, null, saved.stands()));
        assertThat(echoed.stands()).isEqualTo(saved.stands());
        assertThat(echoed.sections().getFirst().points()).isEqualTo(REAR.points());
        assertThat(echoed.seats()).isEqualTo(saved.seats());
        assertThat(hall.getSections().getFirst().getTiering()).isNull();
    }

    @Test
    void emptyStandRequiresExplicitStepsInsteadOfInventingInventory() {
        service.create(new CreateHallRequest("Empty", null, true, null, null, null, null));
        var empty = new UpdateHallSeatsRequest(800, 600, List.of(), List.of(), List.of(),
                null, null, null, List.of(REAR));
        assertThatThrownBy(() -> service.updateSeats(1L, empty))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("empty stand");
    }

    private static final StandItem BALCONY = new StandItem("rear", "Balcony", REAR.points(), REAR.tiering(),
            com.eventticketing.catalog.domain.SurfaceType.CURVED_TIERED, 4);

    private static final StandItem CLEARED_BALCONY = new StandItem(BALCONY.key(), BALCONY.name(), BALCONY.points(),
            BALCONY.tiering(), BALCONY.type(), BALCONY.steps(), true);

    private static final StandItem SIDE = new StandItem("side", "Side", strip(220, 340), REAR.tiering(), REAR.type(), 4);

    private static UpdateHallSeatsRequest removeSurfaces(List<String> confirmed, List<StandItem> remaining,
                                                        SectionItem... sections) {
        return new UpdateHallSeatsRequest(800, 600, List.of(), List.of(), List.of(sections),
                null, null, null, remaining, null, null, null, confirmed);
    }

    private HallResponse createSeatedBalcony() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        return service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                List.of(standSeat(1, false, "rear", 110)), List.of(), List.of(outlinedFare(false, List.of())),
                null, null, null, List.of(BALCONY)));
    }

    @Test
    void clearingTheLastSeatedStandRequiresExplicitIntentAndKeepsItsStructure() {
        var seated = createSeatedBalcony();
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(new Event()));

        assertThatThrownBy(() -> saveZones(BALCONY))
                .isInstanceOf(BusinessRuleException.class).hasMessage("An empty layout cannot replace existing seats.");
        assertThat(service.get(1L)).isEqualTo(seated);

        var cleared = saveZones(CLEARED_BALCONY);
        assertThat(cleared.stands()).containsExactly(BALCONY);
        assertThat(cleared.seats()).isEmpty();
        assertThat(cleared.sections()).isEmpty();
        assertThat(cleared.capacity()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = EventStatus.class, names = {"PUBLISHED", "SOLD_OUT"})
    void oneLiveEventPreventsClearingOrRemovingTheLastSeatedStand(EventStatus status) {
        var seated = createSeatedBalcony();
        var live = new Event();
        live.setStatus(status);
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(new Event(), live));

        assertThatThrownBy(() -> saveZones(CLEARED_BALCONY))
                .isInstanceOf(BusinessRuleException.class).hasMessage("An empty layout cannot replace existing seats.");
        assertThat(service.get(1L)).isEqualTo(seated);
        assertThatThrownBy(() -> service.updateSeats(1L, removeSurfaces(List.of("rear"), List.of())))
                .isInstanceOf(BusinessRuleException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void explicitlyClearingOrRemovingAStandStillProtectsImportedAndBookedSeats(boolean imported) {
        var seated = createSeatedBalcony();
        if (imported) when(stock.protectedSeatIds(1L)).thenReturn(Set.of(20L));
        else when(bookedSeats.findBookedSeatIds(List.of(20L))).thenReturn(List.of(20L));

        String message = imported ? "Cannot delete seats with imported tickets."
                : "Cannot delete seats that have bookings: A1.";
        assertThatThrownBy(() -> saveZones(CLEARED_BALCONY))
                .isInstanceOf(BusinessRuleException.class).hasMessage(message);
        assertThatThrownBy(() -> service.updateSeats(1L, removeSurfaces(List.of("rear"), List.of())))
                .isInstanceOf(BusinessRuleException.class).hasMessage(message);
        assertThat(service.get(1L)).isEqualTo(seated);
    }

    @Test
    void deletingTheLastSurfaceRequiresAnExactConfirmationThatExpiresAfterRemoval() {
        var seated = createSeatedBalcony();
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(new Event()));
        for (var invalid : List.of(removeSurfaces(null, List.of()), removeSurfaces(List.of(), List.of()),
                removeSurfaces(List.of("rear"), null),
                removeSurfaces(List.of("rear", "unknown"), List.of()),
                removeSurfaces(List.of("rear"), List.of(BALCONY)))) {
            assertThatThrownBy(() -> service.updateSeats(1L, invalid))
                    .as("confirmed %s, remaining %s", invalid.confirmedRemovedSurfaceKeys(), invalid.stands())
                    .isInstanceOfAny(BusinessRuleException.class, ConflictException.class);
            assertThat(service.get(1L)).isEqualTo(seated);
        }

        var removal = removeSurfaces(List.of("rear"), List.of());
        var saved = service.updateSeats(1L, removal);
        assertThat(saved.stands()).isEmpty();
        assertThat(service.surfaces(1L)).isEmpty();
        assertThat(saved.seats()).isEmpty();
        assertThat(saved.sections()).isEmpty();
        assertThat(saved.capacity()).isZero();
        assertThatThrownBy(() -> service.updateSeats(1L, removal))
                .isInstanceOfAny(BusinessRuleException.class, ConflictException.class);
    }

    @Test
    void confirmingOneRemovalCannotDeleteAnotherStandOrClearItsSeats() {
        createStandGrid();
        var seated = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                List.of(standSeat(1, false, "rear", 110), standSeat(2, true, "side", 240)),
                List.of(), FARES, null, null, null, List.of(BALCONY, SIDE)));
        assertThatThrownBy(() -> service.updateSeats(1L, removeSurfaces(List.of("rear"), List.of())))
                .isInstanceOfAny(BusinessRuleException.class, ConflictException.class);
        assertThatThrownBy(() -> service.updateSeats(1L, removeSurfaces(List.of("rear"), List.of(SIDE))))
                .isInstanceOfAny(BusinessRuleException.class, ConflictException.class);
        assertThatThrownBy(() -> service.updateSeats(1L, removeSurfaces(List.of("rear"), List.of(SIDE), FARES.get(1))))
                .isInstanceOfAny(BusinessRuleException.class, ConflictException.class);
        assertThat(service.get(1L)).isEqualTo(seated);
        var removed = service.updateSeats(1L, removeSurfaces(List.of("side", "rear"), List.of()));
        assertThat(removed.stands()).isEmpty();
        assertThat(removed.capacity()).isZero();
    }

    private static SectionItem sideZone(Long id, SectionBookingMode mode) {
        return new SectionItem(id, "Side", mode, mode == SectionBookingMode.GENERAL_ADMISSION ? 85 : null,
                SectionShape.POLYGON, SIDE.points(), null, null, "side", null, null, SIDE.key());
    }

    @ParameterizedTest
    @EnumSource(value = SectionBookingMode.class, names = {"EMPTY", "GENERAL_ADMISSION"})
    void removingTheLastChairsKeepsAnEmptyZoneOrPricedAdmissionOnAnotherSurface(SectionBookingMode mode) {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                List.of(standSeat(1, false, "rear", 110)), List.of(),
                List.of(outlinedFare(false, List.of()), sideZone(null, mode)),
                null, null, null, List.of(BALCONY, SIDE)));
        var side = service.getEntity(1L).getSections().getLast();
        side.setId(11L);
        if (mode == SectionBookingMode.GENERAL_ADMISSION) {
            var live = new Event();
            live.setStatus(EventStatus.PUBLISHED);
            live.addPricing(new com.eventticketing.catalog.domain.EventPricing(side, java.math.BigDecimal.TEN));
            when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(live));
        }

        var retained = sideZone(11L, mode);
        assertThatThrownBy(() -> service.updateSeats(1L, removeSurfaces(null, List.of(SIDE), retained)))
                .isInstanceOf(BusinessRuleException.class);
        var saved = service.updateSeats(1L, removeSurfaces(List.of("rear"), List.of(SIDE), retained));
        assertThat(saved.stands()).containsExactly(SIDE);
        assertThat(saved.seats()).isEmpty();
        assertThat(saved.sections()).singleElement().satisfies(zone -> {
            assertThat(zone.id()).isEqualTo(11L);
            assertThat(zone.surfaceKey()).isEqualTo(SIDE.key());
            assertThat(zone.bookingMode()).isEqualTo(mode);
        });
        assertThat(saved.capacity()).isEqualTo(mode == SectionBookingMode.GENERAL_ADMISSION ? 85 : 0);
    }

    @Test
    void deletingTheLastAdmissionSurfaceStillRequiresAnUnbookedSection() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        var admission = saveZones(BALCONY, zone(10L, "Upper", 85, BALCONY.points()));
        var removal = removeSurfaces(List.of("rear"), List.of());
        when(bookings.findBookedSectionIds(List.of(10L))).thenReturn(List.of(10L));
        assertThatThrownBy(() -> service.updateSeats(1L, removal))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("bookings");
        assertThat(service.get(1L)).isEqualTo(admission);

        when(bookings.findBookedSectionIds(List.of(10L))).thenReturn(List.of());
        var removed = service.updateSeats(1L, removal);
        assertThat(removed.stands()).isEmpty();
        assertThat(removed.capacity()).isZero();
    }

    private static SectionItem surfaceGa(String key) {
        return new SectionItem(null, "Upper", SectionBookingMode.GENERAL_ADMISSION, 85, null, List.of(),
                null, null, "ga", null, null, key);
    }

    @Test
    void emptySurfaceThenAdmissionMirrorsStepsWithoutCreatingChairsOrDuplicateViewerBlocks() {
        service.create(new CreateHallRequest("Empty", null, true, null, null, null, null));
        var empty = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(), List.of(),
                List.of(), null, null, null, List.of(BALCONY)));
        assertThat(empty.capacity()).isZero();
        assertThat(empty.seats()).isEmpty();
        var hall = service.getEntity(1L);
        var surface = hall.surface("rear");
        assertThat(hall.getSurfaces()).containsExactly(surface);
        var result = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(), List.of(),
                List.of(surfaceGa("rear")), null, null, null, List.of(BALCONY)));
        assertThat(result.capacity()).isEqualTo(85);
        assertThat(result.sections().getFirst().surfaceKey()).isEqualTo("rear");
        assertThat(result.sections().getFirst().points()).isEqualTo(REAR.points());
        var ga = hall.getSections().getFirst();
        ga.setId(123L);
        assertThat(ga.getSurface()).isSameAs(surface);
        assertThat(hall.getSurfaces()).containsExactly(surface);
        assertThat(ga.getTiering()).isNull();
        var json = new ObjectMapper().valueToTree(SeatMapObject.forHall(hall,true));
        assertThat(json.at("/0/viewerData/stands").isMissingNode()).isTrue();
        assertThat(json.at("/0/viewerData/sections/section:123/heights/4").asInt()).isEqualTo(36);
        var copy = HallLayoutCloner.copyOf(hall);
        assertThat(copy.getSurfaces()).hasSize(1);
        assertThat(copy.getSections().getFirst().getSurface()).isSameAs(copy.surface("rear")).isNotSameAs(surface);
    }

    private static SectionItem zone(Long id, String name, int capacity, List<PointItem> points) {
        return new SectionItem(id, name, SectionBookingMode.GENERAL_ADMISSION, capacity, SectionShape.POLYGON,
                points, null, null, name, null, null, BALCONY.key());
    }

    private static List<PointItem> strip(double left, double right) {
        return List.of(new PointItem(left, 80), new PointItem(right, 80),
                new PointItem(right, 140), new PointItem(left, 140));
    }

    private static SectionItem outlinedFare(boolean vip, List<PointItem> points) {
        var fare = FARES.get(vip ? 1 : 0);
        return new SectionItem(fare.id(), fare.name(), SectionBookingMode.SEATED, null, SectionShape.POLYGON,
                points, null, fare.color(), fare.clientKey(), null, null, "rear");
    }

    private static UpdateHallSeatsRequest outlinedGrid(List<PointItem> regular, List<PointItem> vip) {
        return new UpdateHallSeatsRequest(800, 600, List.of(
                standSeat(1, false, "rear", 110), standSeat(2, true, "rear", 130),
                standSeat(3, true, "rear", 150)), List.of(),
                List.of(outlinedFare(false, regular), outlinedFare(true, vip)), null, null, null, List.of(REAR));
    }

    @Test
    void seatedSectionsKeepTheirOwnBordersOnOneStandIncludingAfterCloneAndOmittedGeometry() {
        createStandGrid();
        var left = strip(90, 125);
        var right = strip(125, 193);
        var saved = service.updateSeats(1L, outlinedGrid(left, right));
        assertThat(saved.sections()).extracting(s -> s.points()).containsExactly(left, right);
        assertThat(saved.seats()).extracting(s -> s.sectionId()).containsExactly(10L, 11L, 11L);
        assertThat(saved.stands()).containsExactly(REAR);
        var copy = HallLayoutCloner.copyOf(service.getEntity(1L));
        assertThat(copy.getSections()).extracting(Section::getPoints).containsExactly(left, right);
        var again = service.updateSeats(1L, outlinedGrid(null, null));
        assertThat(again.sections()).isEqualTo(saved.sections());
    }

    @Test
    void rejectsSeatedOutlineOutsideStandOverlapCutChairAndInvalidPath() {
        createStandGrid();
        assertThatThrownBy(() -> service.updateSeats(1L, outlinedGrid(strip(75, 125), strip(125, 190))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("inside surface");
        createStandGrid();
        assertThatThrownBy(() -> service.updateSeats(1L, outlinedGrid(strip(80, 132), strip(125, 190))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("overlaps");
        createStandGrid();
        assertThatThrownBy(() -> service.updateSeats(1L, outlinedGrid(strip(90, 119), strip(125, 190))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("outside section");
        createStandGrid();
        assertThatThrownBy(() -> service.updateSeats(1L, outlinedGrid(strip(90, 125).subList(0, 2), strip(125, 190))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("corners");
    }

    @Test
    void splitWithoutDrawnBoundariesUsesDisjointChairFootprintsAndKeepsIds() {
        createStandGrid();
        var result = service.updateSeats(1L, outlinedGrid(List.of(), List.of()));
        assertThat(result.sections()).allSatisfy(s -> {
            assertThat(s.points()).hasSize(4);
            assertThat(s.surfaceKey()).isEqualTo("rear");
        });
        assertThat(result.seats()).extracting(s -> s.id()).containsExactly(20L, 21L, 22L);
        var left = result.sections().getFirst().points();
        var right = result.sections().getLast().points();
        assertThat(SectionGeometry.contains(left, 116, 105)).isTrue();
        assertThat(SectionGeometry.contains(left, 136, 105)).isFalse();
        assertThat(SectionGeometry.contains(right, 136, 105)).isTrue();
        assertThat(service.updateSeats(1L, outlinedGrid(left, right)).sections()).isEqualTo(result.sections());
    }

    @Test
    void newSeatWithoutAFareKeyUsesItsOwnStandBoundaryOnly() {
        createStandGrid();
        var request = outlinedGrid(strip(90, 125), strip(125, 193));
        var chairs = new ArrayList<>(request.seats());
        chairs.add(new SeatEditItem(null, "A4", "A", 1, 4, 170, 100, 0, 12, 10, null,
                null, null, null, null, "rear"));
        var saved = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, chairs, List.of(),
                request.sections(), null, null, null, request.stands()));
        assertThat(saved.seats().getLast().sectionId()).isEqualTo(11L);
    }

    @Test
    void rotatedSeatCornersMustStayInsideTheChosenSection() {
        createStandGrid();
        var request = outlinedGrid(strip(90, 122), strip(125, 193));
        var chairs = new ArrayList<>(request.seats());
        chairs.set(0, new SeatEditItem(20L, "A1", "A", 1, 1, 110, 100, 45, 12, 10, "Regular",
                "regular", 1, 1, null, "rear"));
        var rotated = new UpdateHallSeatsRequest(800, 600, chairs, List.of(),
                request.sections(), null, null, null, request.stands());
        assertThatThrownBy(() -> service.updateSeats(1L, rotated)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("A1").hasMessageContaining("outside section");
    }

    @Test
    void standResizeWithoutSectionsKeepsAutomaticBoundaryInSync() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        var chairs = List.of(standSeat(1, false, "rear", 110));
        service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, chairs, List.of(),
                List.of(outlinedFare(false, List.of())), null, null, null, List.of(REAR)));
        var wide = new StandItem("rear", "Rear stand", strip(80, 280), REAR.tiering());
        var saved = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, chairs, null,
                null, null, null, null, List.of(wide)));
        assertThat(saved.sections().getFirst().points()).isEqualTo(wide.points());
    }

    private HallResponse saveZones(StandItem stand, SectionItem... items) {
        return service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(), List.of(),
                List.of(items), null, null, null, List.of(stand)));
    }

    @Test
    void admissionZonesShareOneTerraceAndKeepSectionIdsWhenDividersMove() {
        service.create(new CreateHallRequest("Upper", null, true, null, null, null, null));
        var result = saveZones(BALCONY, zone(null, "Left", 50, strip(80, 120)),
                zone(null, "Centre", 80, strip(120, 160)), zone(null, "Right", 50, strip(160, 200)));
        assertThat(result.capacity()).isEqualTo(180);
        assertThat(result.seats()).isEmpty();
        assertThat(result.stands()).containsExactly(BALCONY);
        assertThat(result.sections()).hasSize(3).allSatisfy(section -> {
            assertThat(section.surfaceKey()).isEqualTo("rear");
            assertThat(section.tiering().heights()).containsEntry("4", 36);
        });
        var hall = service.getEntity(1L);
        for (int i = 0; i < 3; i++) hall.getSections().get(i).setId(10L + i);
        // Leave a clear aisle between the last two zones.
        var edited = saveZones(BALCONY, zone(10L, "Left", 50, strip(80, 110)),
                zone(11L, "Centre", 80, strip(110, 156)), zone(12L, "Right", 50, strip(160, 200)));
        assertThat(edited.sections()).extracting(s -> s.id()).containsExactly(10L, 11L, 12L);
        assertThat(edited.sections().get(1).points()).isEqualTo(strip(110, 156));
        var copy = HallLayoutCloner.copyOf(hall);
        assertThat(copy.getSections()).allSatisfy(s -> assertThat(s.getSurface()).isSameAs(copy.surface("rear")));
        assertThat(copy.getSections().get(1).getPoints()).isEqualTo(strip(110, 156));
        var merged = saveZones(BALCONY, zone(11L, "Upper", 180, strip(110, 156)));
        // Removing neighbours must not expand a manually drawn GA area.
        assertThat(merged.sections().getFirst().points()).isEqualTo(strip(110, 156));
    }

    @Test
    void mixedSurfaceKeepsTheEmptySectionAndValidatesAllThreeBoundaries() {
        service.create(new CreateHallRequest("Mixed", null, true, null, null, null, null));
        var blank = new SectionItem(null, "Future", SectionBookingMode.EMPTY, null, null, strip(120, 140),
                null, null, "Future", null, null, "rear");
        var seats = new SectionItem(null, "Seats", SectionBookingMode.SEATED, null, null, strip(140, 200),
                null, null, "Seats", null, null, "rear");
        var saved = saveZones(BALCONY, zone(null, "GA", 20, strip(80, 120)), blank, seats);
        assertThat(saved.sections()).hasSize(3);
        assertThat(saved.sections().getFirst().points()).isEqualTo(strip(80, 120));
        service.create(new CreateHallRequest("Overlap", null, true, null, null, null, null));
        assertThatThrownBy(() -> saveZones(BALCONY, zone(null, "GA", 20, strip(80, 145)), seats))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("overlaps");
    }

    @Test
    void splitAdmissionRejectsOverlapsMissingBoundariesAndInvalidCapacity() {
        var left = zone(null, "Left", 50, strip(80, 120));
        for (var invalid : List.of(zone(null, "Right", 50, strip(119.95, 200)),
                zone(null, "Right", 50, strip(120, 200.01)), zone(null, "Right", 50, List.of()),
                zone(null, "Right", 0, strip(120, 200)),
                new SectionItem(null, "Right", SectionBookingMode.SEATED, null, null, List.of(),
                        null, null, "Right", null, null, "rear"))) {
            service.create(new CreateHallRequest("Upper", null, true, null, null, null, null));
            assertThatThrownBy(() -> saveZones(BALCONY, left, invalid)).isInstanceOf(BusinessRuleException.class);
        }
    }

    @Test
    void splitAdmissionRejectsCrossingACutoutEvenWithAllCornersOnTheStand() {
        service.create(new CreateHallRequest("Upper", null, true, null, null, null, null));
        var concave = new StandItem("rear", "Concave", List.of(new PointItem(80, 80), new PointItem(200, 80),
                new PointItem(200, 140), new PointItem(180, 140), new PointItem(180, 110),
                new PointItem(160, 110), new PointItem(160, 140), new PointItem(80, 140)),
                BALCONY.tiering(), BALCONY.type(), 4);
        assertThatThrownBy(() -> saveZones(concave, zone(null, "Left", 60, strip(80, 120)),
                zone(null, "Right", 70, strip(120, 200))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("inside surface");
    }

    @Test
    void admissionSurfaceCannotLeaveAnUnassignedSeat() {
        service.create(new CreateHallRequest("Mixed", null, true, null, null, null, null));
        var seat = new SeatEditItem(null, "A-1", "A", 1, 1, 300, 250, 0, 12, 10, null, null);
        assertThatThrownBy(() -> service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(seat), List.of(),
                List.of(surfaceGa("rear")), null, null, null, List.of(BALCONY))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Choose a section");
    }

    @Test
    void rotatedZoneEdgesAcceptOnlyFloatingPointNoise() {
        service.create(new CreateHallRequest("Upper", null, true, null, null, null, null));
        var a = new PointItem(100, 60);
        var b = new PointItem(200, 110);
        var c = new PointItem(180, 150);
        var d = new PointItem(80, 100);
        var top = new PointItem(150, 85 - 1e-8);
        var bottom = new PointItem(130, 125);
        var rotated = new StandItem("rear", "Raised", List.of(a, b, c, d), BALCONY.tiering(), BALCONY.type(), 4);
        var result = saveZones(rotated, zone(null, "Left", 50, List.of(a, top, bottom, d)),
                zone(null, "Right", 80, List.of(top, b, c, bottom)));
        assertThat(result.capacity()).isEqualTo(130);
    }

    @Test
    void unknownSurfaceRejectedEvenWithoutChairs() {
        service.create(new CreateHallRequest("Empty", null, true, null, null, null, null));
        var invalid = new UpdateHallSeatsRequest(800, 600, List.of(), List.of(), List.of(surfaceGa("missing")),
                null, null, null, List.of(BALCONY));
        assertThatThrownBy(() -> service.updateSeats(1L, invalid))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Unknown surface");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyPricedStandSectionsMayBeUsedOnAnAlreadyPublishedEvent(boolean priced) {
        createStandGrid();
        var hall = service.getEntity(1L);
        var live = new Event();
        live.setId(17L);
        live.setName("Concert");
        live.setStatus(EventStatus.PUBLISHED);
        live.setLayout(hall);
        for (var section : hall.getSections()) {
            if (priced || section.getId() == 10L) {
                live.addPricing(new com.eventticketing.catalog.domain.EventPricing(section, java.math.BigDecimal.TEN));
            }
        }
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(live));
        var change = splitStand(standSeat(1, false, "rear", 110), List.of(REAR));
        if (priced) assertThat(service.updateSeats(1L, change).seats()).hasSize(3);
        else assertThatThrownBy(() -> service.updateSeats(1L, change))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("VIP").hasMessageContaining("Concert");
    }

    @Test
    void standViewerOverlayUsesSortedPhysicalSeatIdsAcrossSectionsOnlyIn3d() {
        createStandGrid();
        service.updateSeats(1L, splitStand(standSeat(1, false, "rear", 110), List.of(REAR)));
        var hall = service.getEntity(1L);
        java.util.Collections.reverse(hall.getSeats());
        assertThat(SeatMapObject.forHall(hall, false)).isEmpty();
        var json = new ObjectMapper().valueToTree(SeatMapObject.forHall(hall, true));
        assertThat(json.size()).isOne();
        assertThat(json.at("/0/objectType").asText()).isEqualTo("SEATING_TIERS");
        var stands = json.at("/0/viewerData/stands");
        assertThat(stands.size()).isOne();
        assertThat(stands.at("/0/key").asText()).isEqualTo("rear");
        assertThat(stands.at("/0/seatIds").toString()).isEqualTo("[20,21,22]");
        assertThat(stands.at("/0/tiering/base").asInt()).isEqualTo(12);
        assertThat(stands.at("/0/points").size()).isEqualTo(4);
    }

    @Test
    void standEditsRejectUnknownOrDuplicateKeysAndSeatsOutsideThePhysicalFootprint() {
        for (var invalid : List.of(
                splitStand(standSeat(1, false, "missing", 110), List.of(REAR)),
                splitStand(standSeat(1, false, "rear", 110), List.of(REAR, REAR)),
                splitStand(standSeat(1, false, "rear", 320), List.of(REAR)))) {
            createStandGrid();
            assertThatThrownBy(() -> service.updateSeats(1L, invalid))
                    .isInstanceOf(BusinessRuleException.class).hasMessageMatching("(?i).*stand.*");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void keepingTheSameStandDoesNotAllowRepricingBookedOrImportedSeats(boolean imported) {
        createStandGrid();
        service.updateSeats(1L, splitStand(standSeat(1, false, "rear", 110), List.of(REAR)));
        if (imported) when(stock.protectedSeatIds(1L)).thenReturn(Set.of(20L));
        else when(bookedSeats.findBookedSeatIds(List.of(20L))).thenReturn(List.of(20L));
        var repriced = splitStand(standSeat(1, true, "rear", 110), List.of(REAR));
        assertThatThrownBy(() -> service.updateSeats(1L, repriced))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining(imported ? "imported ticket" : "bookings");
    }

    private static SectionItem tableZone() {
        return new SectionItem(10L, "VIP", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE,
                List.of(new PointItem(0, 0), new PointItem(750, 0), new PointItem(750, 180), new PointItem(0, 180)),
                null, "#112233", "vip", null);
    }

    private static LayoutObjectItem table(Long id, String key, int x, Integer capacity, String sales, String tickets) {
        return new LayoutObjectItem(id, LayoutObjectType.TABLE, TableShape.RECTANGLE, key.toUpperCase(),
                x, 50, 0, 0, 70, 40, 30, key, "vip", capacity, sales, tickets);
    }

    private static SeatEditItem chair(int number, String tableKey) {
        return new SeatEditItem(19L + number, "A" + number, "A", 1, number, 90 + number * 20, 100,
                0, 12, 10, "VIP", "vip", null, null, tableKey);
    }

    @Test
    void independentStandKeepsItsKeyNextToAPromotedTerraceAndATableOnTheFloor() {
        service.create(new CreateHallRequest("Dinner", null, true, 1, 1, null, null));
        var zone = new SectionItem(10L, "VIP", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE,
                tableZone().points(), null, "#112233", "vip", null, REAR.tiering());
        var other = new StandItem("upper", "Upper", List.of(new PointItem(300, 200), new PointItem(500, 200),
                new PointItem(500, 300), new PointItem(300, 300)), REAR.tiering(), REAR.type(), 4);
        var saved = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(chair(1, "a")),
                List.of(table(null, "a", 100, null, "WHOLE_TABLE", "PER_TABLE")), List.of(zone, band(null, 50)),
                null, null, null, List.of(other)));
        assertThat(saved.capacity()).isEqualTo(51);
        assertThat(saved.stands()).hasSize(2).contains(other);
        assertThat(saved.sections().getFirst().surfaceKey()).isNull();
        assertThat(saved.sections().getFirst().points()).isEqualTo(zone.points());
        assertThat(saved.sections().getLast().surfaceKey()).isNotBlank().isNotEqualTo(other.key());
        assertThat(saved.seats().getFirst().standKey()).isNull();
        assertThat(saved.seats().getFirst().tableKey()).isEqualTo("a");
    }

    @Test
    void tablesAndFreeChairsCountPlacesOnceWithoutGuessingMembershipByLabelOrPosition() {
        service.create(new CreateHallRequest("Dinner", null, true, 1, 4, null, null));
        var chairs = List.of(chair(1, "a"), chair(2, "a"), chair(3, "b"), chair(4, null));
        var objects = List.of(table(null, "a", 100, 20, "WHOLE_TABLE", "PER_SEAT"),
                table(null, "b", 200, null, "INDIVIDUAL_SEATS", "PER_SEAT"),
                table(null, "c", 300, 6, "WHOLE_TABLE", "PER_TABLE"));
        var saved = service.updateSeats(1L,
                new UpdateHallSeatsRequest(800, 600, chairs, objects, List.of(tableZone(), band(null, 50))));
        assertThat(saved.capacity()).isEqualTo(60);
        assertThat(saved.seats()).extracting(s -> s.tableKey()).containsExactly("a", "a", "b", null);
        assertThat(saved.layoutObjects()).extracting(t -> t.guestCapacity()).containsExactly(2, 1, 6);
        assertThat(saved.layoutObjects()).extracting(t -> t.sectionId()).containsExactly(10L, 10L, 10L);
    }

    @Test
    void tableMembershipUsesTheEntityAndAnOlderEditorCannotSilentlyOrphanItsChairs() {
        service.create(new CreateHallRequest("Dinner", null, true, 1, 1, null, null));
        var first = table(null, "dinner", 100, 1, "INDIVIDUAL_SEATS", "PER_SEAT");
        var door = new LayoutObjectItem(null, LayoutObjectType.GATE, TableShape.RECTANGLE,
                "Door", 180, 50, 0, 0, 70, 40, 30);
        service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(chair(1, "dinner")),
                List.of(door, first), List.of(tableZone())));
        var hall = service.getEntity(1L);
        var table = hall.getTables().getFirst();
        assertThat(hall.getLayoutObjects()).singleElement()
                .satisfies(o -> assertThat(o.getObjectType()).isEqualTo(LayoutObjectType.GATE));
        assertThat(hall.getSeats().getFirst().getTable()).isSameAs(table);
        assertThat(table.getSurface()).isSameAs(hall.surface("@floor"));
        table.setId(73L);
        hall.getLayoutObjects().getFirst().setId(73L);
        var editedDoor = new LayoutObjectItem(73L, LayoutObjectType.GATE, TableShape.RECTANGLE,
                "New door", 210, 50, 0, 0, 70, 40, 30);
        var moved = table(73L, "dinner", 130, 1, "INDIVIDUAL_SEATS", "PER_SEAT");
        var edited = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(chair(1, null)),
                List.of(moved, editedDoor), List.of(tableZone())));
        assertThat(edited.layoutObjects()).hasSize(2);
        assertThat(hall.getLayoutObjects().getFirst().getLabel()).isEqualTo("New door");
        assertThat(table.getLayoutX()).isEqualTo(130);
        assertThat(hall.getSeats().getFirst().getTable()).isSameAs(table);
        assertThatThrownBy(() -> service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                List.of(chair(1, null)), List.of(editedDoor), List.of(tableZone()))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Detach the chairs");
    }

    @Test
    void chairlessConversionNeedsExplicitCapacityAndNeverInventsASeat() {
        service.create(new CreateHallRequest("Dinner", null, true, 1, 1, null, null));
        var first = table(null, "a", 100, null, "WHOLE_TABLE", "PER_TABLE");
        service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                List.of(chair(1, "a")), List.of(first), List.of(tableZone())));
        service.getEntity(1L).getTables().getFirst().setId(75L);
        var conversion = table(75L, "a", 140, 8, "WHOLE_TABLE", "PER_TABLE");
        var saved = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(),
                List.of(conversion), List.of(tableZone())));
        assertThat(saved.capacity()).isEqualTo(8);
        assertThat(saved.seats()).isEmpty();
        assertThat(saved.layoutObjects().getFirst().id()).isEqualTo(75L);
        assertThat(saved.layoutObjects().getFirst().ticketMode()).isEqualTo("PER_TABLE");
    }

    @Test
    void tableDefaultsAndMemberIdsSurviveOldEditorGeometryUpdates() {
        service.create(new CreateHallRequest("Dinner", null, true, 1, 1, null, null));
        service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(chair(1, "a")),
                List.of(table(null, "a", 100, 1, "WHOLE_TABLE", "PER_SEAT")), List.of(tableZone())));
        service.getEntity(1L).getTables().getFirst().setId(75L);
        Event published = new Event();
        published.setStatus(EventStatus.PUBLISHED);
        published.addPricing(new com.eventticketing.catalog.domain.EventPricing(
                service.getEntity(1L).getSections().getFirst(), java.math.BigDecimal.TEN));
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(published));
        var legacy = new LayoutObjectItem(75L, LayoutObjectType.TABLE, TableShape.RECTANGLE, "A",
                135, 50, 0, 0, 70, 40, 30);
        var result = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                List.of(assignment(20L, 1, null, null)), List.of(legacy), null, null, null, true));
        assertThat(result.seats().getFirst().tableKey()).isEqualTo("a");
        assertThat(result.layoutObjects().getFirst().layoutX()).isEqualTo(135);
        assertThat(result.layoutObjects().getFirst().sellingMode()).isEqualTo("WHOLE_TABLE");
        var converted = table(75L, "a", 135, 1, "INDIVIDUAL_SEATS", "PER_SEAT");
        assertThatThrownBy(() -> service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                List.of(chair(1, "a")), List.of(converted), List.of(tableZone()))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("in use");
    }

    @Test
    void chairlessTableWithADraftEventOverrideCannotBeDropped() {
        service.create(new CreateHallRequest("Dinner", null, true, 1, 1, null, null));
        service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(),
                List.of(table(null, "a", 100, 5, "WHOLE_TABLE", "PER_TABLE")), List.of(tableZone())));
        service.getEntity(1L).getTables().getFirst().setId(75L);
        Event draft = new Event();
        draft.getTableOverrides().add(new EventTableOverride(75L, "WHOLE_TABLE", "PER_TABLE", null));
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(draft));
        when(halls.countTables(1L)).thenReturn(1L);
        assertThatThrownBy(() -> service.updateSeats(1L,
                new UpdateHallSeatsRequest(800, 600, List.of(), List.of(), List.of(tableZone()))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("in use");
    }

    @Test
    void importedSeatCodesCanStayWhenAFreeDrawingBecomesAWholeTablePerSeat() {
        prepareLiveDrawing();
        when(stock.protectedSeatIds(1L)).thenReturn(Set.of(20L, 21L));
        var result = service.updateSeats(1L, configureDrawing("PER_SEAT"));
        assertThat(result.seats()).extracting(s -> s.id()).containsExactly(20L, 21L);
        assertThat(result.layoutObjects().getFirst().sellingMode()).isEqualTo("WHOLE_TABLE");
    }

    @Test
    void confirmationCannotStrandImportedSeatCodesInASingleTablePass() {
        prepareLiveDrawing();
        when(stock.protectedSeatIds(1L)).thenReturn(Set.of(20L, 21L));
        assertThatThrownBy(() -> service.updateSeats(1L, configureDrawing("PER_TABLE")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("imported seat tickets");
    }

    @Test
    void aHoldInAnotherEventOnTheSameLayoutProtectsANewlyLinkedChair() {
        Event first = prepareLiveDrawing();
        Event second = new Event();
        second.setStatus(EventStatus.PUBLISHED);
        second.setId(43L);
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(first, second));
        when(bookedSeats.occupiedSeatIds(List.of(42L, 43L), clock.instant())).thenReturn(Set.of(21L));
        assertThatThrownBy(() -> service.updateSeats(1L, configureDrawing("PER_SEAT")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("on hold");
    }

    @Test
    void confirmedEditMustFitPublishedBookingLimit() {
        prepareLiveDrawing().setMaxTicketsPerBooking(1);
        assertThatThrownBy(() -> service.updateSeats(1L, configureDrawing("PER_SEAT")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("booking limit");
    }

    private Event prepareLiveDrawing() {
        service.create(new CreateHallRequest("Festival", null, true, 1, 2, null, null));
        var drawing = new LayoutObjectItem(null, LayoutObjectType.TABLE, TableShape.RECTANGLE, "A",
                100, 50, 0, 0, 70, 40, 30);
        service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(chair(1, null), chair(2, null)),
                List.of(drawing), List.of(tableZone())));
        var hall = service.getEntity(1L);
        hall.getTables().getFirst().setId(75L);
        var event = new Event();
        event.setId(42L);
        event.setStatus(EventStatus.PUBLISHED);
        event.setExternalSeatTickets(true);
        event.addPricing(new com.eventticketing.catalog.domain.EventPricing(
                hall.getSections().getFirst(), java.math.BigDecimal.TEN));
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(event));
        return event;
    }

    private UpdateHallSeatsRequest configureDrawing(String mode) {
        return new UpdateHallSeatsRequest(800, 600, List.of(chair(1, "a"), chair(2, "a")),
                List.of(table(75L, "a", 100, 2, "WHOLE_TABLE", mode)), List.of(tableZone()), null, null, true);
    }

    @Test
    void invalidTableCombinationsAndMissingOrDuplicateKeysAreRejected() {
        var valid = table(null, "a", 100, 1, "WHOLE_TABLE", "PER_TABLE");
        for (var objects : List.of(List.of(valid, valid),
                List.of(table(null, "a", 100, 1, "INDIVIDUAL_SEATS", "PER_TABLE")),
                List.of(table(null, "different", 100, 1, "WHOLE_TABLE", "PER_TABLE")))) {
            service.create(new CreateHallRequest("Dinner", null, true, 1, 1, null, null));
            assertThatThrownBy(() -> service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                    List.of(chair(1, "a")), objects, List.of(tableZone()))))
                    .isInstanceOf(BusinessRuleException.class);
        }
        service.create(new CreateHallRequest("Dinner", null, true, 1, 1, null, null));
        var chairless = table(null, "a", 100, 4, "WHOLE_TABLE", "PER_SEAT");
        assertThatThrownBy(() -> service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600,
                List.of(chair(1, null)), List.of(chairless), List.of(tableZone()))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("without chairs");
    }

    @Test
    void physicalOrderIsIndependentOfTicketsAndSurvivesLegacyEditsUntilReset() {
        var hall = service.create(new CreateHallRequest("Theatre", null, true, 1, 2, null, null));
        when(stock.protectedSeatIds(hall.id())).thenReturn(Set.of(20L));
        var manual = List.of(assignment(20L, 1, 3, 4), assignment(21L, 2, 3, 1));
        var saved = service.updateSeats(hall.id(), new UpdateHallSeatsRequest(800, 600, manual, null, null));
        assertThat(saved.seats()).anyMatch(s -> s.id() == 20L && s.label().equals("A1") && s.seatNumber() == 1
                && s.assignmentBlock() == 3 && s.assignmentPosition() == 4);
        var legacy = List.of(
                new SeatEditItem(20L, "A1", "A", 1, 1, 110, 100, 0, 12, 10, "Main Section"),
                assignment(21L, 2, null, null));
        var unchanged = service.updateSeats(hall.id(), new UpdateHallSeatsRequest(800, 600, legacy, null, null));
        assertThat(unchanged.seats()).isEqualTo(saved.seats());

        var swap = List.of(assignment(20L, 1, 3, 1), assignment(21L, 2, 3, 4));
        var swapped = service.updateSeats(hall.id(), new UpdateHallSeatsRequest(800, 600, swap, null, null));
        assertThat(swapped.seats()).anyMatch(s -> s.id() == 20L && s.assignmentPosition() == 1)
                .anyMatch(s -> s.id() == 21L && s.assignmentPosition() == 4);
        var reset = List.of(assignment(20L, 1, 0, 0), legacy.getLast());
        var cleared = service.updateSeats(hall.id(), new UpdateHallSeatsRequest(800, 600, reset, null, null));
        assertThat(cleared.seats()).anyMatch(s -> s.id() == 20L && s.assignmentBlock() == null && s.assignmentPosition() == null)
                .anyMatch(s -> s.id() == 21L && s.assignmentBlock() == 3 && s.assignmentPosition() == 4);
    }

    @Test
    void invalidAssignmentPairsAreRejectedBeforeChangingSeats() {
        var hall = service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        for (var item : List.of(assignment(20L, 1, 1, null), assignment(20L, 1, null, 1),
                assignment(20L, 1, 0, 1), assignment(20L, 1, 1, 0), assignment(20L, 1, -1, 1),
                assignment(20L, 1, 5001, 1), assignment(20L, 1, 1, 5001))) {
            var request = new UpdateHallSeatsRequest(800, 600, List.of(item), null, null);
            assertThatThrownBy(() -> service.updateSeats(hall.id(), request))
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining("block and position");
        }
        verify(entityManager, never()).flush();
        assertThat(service.get(hall.id()).seats()).isEqualTo(hall.seats());
    }

    @Test
    void positionsAreUniqueWithinOneBlockAndIncludePreservedAssignments() {
        var hall = service.create(new CreateHallRequest("Theatre", null, true, 1, 2, null, null));
        var valid = List.of(assignment(20L, 1, 1, 1), assignment(21L, 2, 2, 1));
        service.updateSeats(hall.id(), new UpdateHallSeatsRequest(800, 600, valid, null, null));
        var duplicate = List.of(assignment(20L, 1, null, null), assignment(21L, 2, 1, 1));
        assertThatThrownBy(() -> service.updateSeats(hall.id(),
                new UpdateHallSeatsRequest(800, 600, duplicate, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Duplicate assignment position");
    }

    @Test
    void separateNewSectionsCanShareNamesAndPhysicalPositions() {
        var hall = service.create(new CreateHallRequest("Theatre", null, true, null, null, null, null));
        service.getEntity(1L).gridFloor();
        var left = new SectionItem(null, "VIP", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE,
                List.of(new PointItem(0, 0), new PointItem(200, 0), new PointItem(200, 200), new PointItem(0, 200)),
                null, "#112233", "left", null, null, "@floor");
        var right = new SectionItem(null, "VIP", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE,
                List.of(new PointItem(220, 0), new PointItem(420, 0), new PointItem(420, 200), new PointItem(220, 200)),
                null, "#112233", "right", null, null, "@floor");
        var seats = List.of(
                new SeatEditItem(null, "LA1", "A", 1, 1, 100, 100, 0, 12, 10, "VIP", "left", 1, 1),
                new SeatEditItem(null, "RA1", "A", 1, 1, 300, 100, 0, 12, 10, "VIP", "right", 1, 1));
        var saved = service.updateSeats(hall.id(), new UpdateHallSeatsRequest(800, 600, seats, null, List.of(left, right)));
        assertThat(saved.seats()).hasSize(2).allMatch(s -> s.assignmentBlock() == 1 && s.assignmentPosition() == 1);
    }

    /** A database writes new seats out before it answers any question, so none may be asked while a seat has no section. */
    @Test
    void aSectionCanGoWhileAnotherOneGetsNewSeats() {
        service.create(new CreateHallRequest("Stadium", null, true, null, null, null, null));
        var hall = service.getEntity(1L);
        hall.gridFloor();
        var shape = List.of(new PointItem(0, 0), new PointItem(200, 0), new PointItem(200, 200), new PointItem(0, 200));
        var stays = new SectionItem(null, "101", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE, shape,
                null, "#112233", "stays", null, null, "@floor");
        var goes = new SectionItem(null, "102", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE,
                shape.stream().map(p -> new PointItem(p.x() + 220, p.y())).toList(),
                null, "#112233", "goes", null, null, "@floor");
        service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(
                new SeatEditItem(null, "101-1", "A", 1, 1, 100, 100, 0, 12, 10, "101", "stays"),
                new SeatEditItem(null, "102-1", "A", 1, 1, 300, 100, 0, 12, 10, "102", "goes")), null, List.of(stays, goes)));
        for (int i = 0; i < 2; i++) {
            hall.getSections().get(i).setId(10L + i);
            hall.getSeats().get(i).setId(20L + i);
        }
        var asked = new ArrayList<Object>();
        org.mockito.stubbing.Answer<List<Long>> question = call -> {
            assertThat(hall.getSeats()).allMatch(seat -> seat.getSection() != null);
            asked.add(call.getArgument(0));
            return List.of();
        };
        when(bookings.findBookedSectionIds(any())).thenAnswer(question);
        when(bookedSeats.findBookedSeatIds(any())).thenAnswer(question);
        var saved = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(
                new SeatEditItem(20L, "101-1", "A", 1, 1, 100, 100, 0, 12, 10, "101", "stays"),
                new SeatEditItem(null, "101-2", "A", 1, 2, 120, 100, 0, 12, 10, "101", "stays")), null,
                List.of(new SectionItem(10L, "101", SectionBookingMode.SEATED, null, SectionShape.RECTANGLE, shape,
                        null, "#112233", "stays", null, null, "@floor"))));
        assertThat(asked).contains(List.of(11L), List.of(21L));
        assertThat(saved.sections()).extracting(s -> s.id()).containsExactly(10L);
        assertThat(saved.seats()).extracting(s -> s.label()).containsExactlyInAnyOrder("101-1", "101-2");
    }

    @Test
    void reversingAnExistingRowFreesConflictingLabelsBeforeReassigningThem() {
        var grid = service.create(new CreateHallRequest("Auditorium", null, true, 1, 3, null, null));
        var hall = halls.findById(grid.id()).orElseThrow();
        var snapshots = new ArrayList<List<String>>();
        doAnswer(call -> {
            snapshots.add(hall.getSeats().stream().map(s -> s.getLabel()).toList());
            return null;
        }).when(entityManager).flush();
        var seats = List.of(
                new SeatEditItem(20L, "A2", "A", 1, 2, 100, 100, 0, 12, 10, "Main Section"),
                new SeatEditItem(21L, "A1", "A", 1, 1, 120, 100, 0, 12, 10, "Main Section"),
                new SeatEditItem(22L, "~1", "A", 1, 3, 140, 100, 0, 12, 10, "Main Section"));
        var request = new UpdateHallSeatsRequest(800, 600, seats, null, null);
        var saved = service.updateSeats(grid.id(), request);
        assertThat(snapshots).hasSize(2);
        assertThat(snapshots.getFirst()).doesNotHaveDuplicates().doesNotContain("A1", "A2", "~1");
        assertThat(snapshots.getLast()).containsExactly("A2", "A1", "~1");
        assertThat(saved.seats()).anyMatch(s -> s.id() == 20L && s.label().equals("A2"));
        snapshots.clear();
        service.updateSeats(grid.id(), request);
        assertThat(snapshots).hasSize(1);
    }

    @Test
    void bookingPreventsRowSwapBeforeAnyTemporaryLabelIsWritten() {
        var grid = service.create(new CreateHallRequest("Auditorium", null, true, 1, 2, null, null));
        var seats = List.of(
                new SeatEditItem(20L, "A2", "A", 1, 2, 100, 100, 0, 12, 10, "Main Section"),
                new SeatEditItem(21L, "A1", "A", 1, 1, 120, 100, 0, 12, 10, "Main Section"));
        when(bookedSeats.findBookedSeatIds(List.of(20L, 21L))).thenReturn(List.of(21L));
        var request = new UpdateHallSeatsRequest(800, 600, seats, null, null);
        assertThatThrownBy(() -> service.updateSeats(grid.id(), request))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("bookings: A2");
        var order = inOrder(events, halls, bookedSeats);
        order.verify(events).findByLayoutForUpdate(grid.id());
        order.verify(halls).findByIdForUpdate(grid.id());
        order.verify(bookedSeats).findBookedSeatIds(List.of(20L, 21L));
        verify(entityManager, never()).flush();
        assertThat(service.get(grid.id()).seats()).isEqualTo(grid.seats());
    }

    @Test
    void importedAndBookedSeatsKeepAllNumberingFieldsEvenWithCustomLabels() {
        var grid = service.create(new CreateHallRequest("Auditorium", null, true, 1, 1, null, null));
        when(bookedSeats.findBookedSeatIds(List.of(20L))).thenReturn(List.of(20L));
        for (var change : List.of(
                new SeatEditItem(20L, "New", "A", 1, 1, 100, 100, 0, 12, 10, "Main Section"),
                new SeatEditItem(20L, "A1", "A", 1, 2, 100, 100, 0, 12, 10, "Main Section"),
                new SeatEditItem(20L, "A1", "B", 1, 1, 100, 100, 0, 12, 10, "Main Section"),
                new SeatEditItem(20L, "A1", "A", 2, 1, 100, 100, 0, 12, 10, "Main Section"))) {
            var request = new UpdateHallSeatsRequest(800, 600, List.of(change), null, null);
            when(stock.protectedSeatIds(grid.id())).thenReturn(Set.of(20L));
            assertThatThrownBy(() -> service.updateSeats(grid.id(), request))
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining("A1 with an imported ticket");
            when(stock.protectedSeatIds(grid.id())).thenReturn(Set.of());
            assertThatThrownBy(() -> service.updateSeats(grid.id(), request))
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining("bookings: A1");
        }
        verify(entityManager, never()).flush();
        assertThat(service.get(grid.id()).seats()).isEqualTo(grid.seats());
    }

    @Test
    void movingProtectedSeatsDoesNotPreventRenumberingAnUnrelatedSeat() {
        var grid = service.create(new CreateHallRequest("Auditorium", null, true, 1, 3, null, null));
        when(stock.protectedSeatIds(grid.id())).thenReturn(Set.of(20L));
        var seats = List.of(
                new SeatEditItem(20L, "A1", "A", 1, 1, 100, 100, 0, 12, 10, "Main Section"),
                new SeatEditItem(21L, "A2", "A", 1, 2, 120, 100, 0, 12, 10, "Main Section"),
                new SeatEditItem(22L, "A-09", "A", 1, 9, 140, 100, 0, 12, 10, "Main Section"));
        var saved = service.updateSeats(grid.id(), new UpdateHallSeatsRequest(800, 600, seats, null, null));
        verify(bookedSeats).findBookedSeatIds(List.of(22L));
        verifyNoMoreInteractions(bookedSeats);
        assertThat(saved.seats()).anyMatch(s -> s.id() == 20L && s.layoutX() == 100)
                .anyMatch(s -> s.id() == 21L && s.layoutX() == 120)
                .anyMatch(s -> s.id() == 22L && s.seatNumber() == 9 && s.label().equals("A-09"));
    }

    @Test
    void ambiguousSeatIdsAndLabelsAreRejectedBeforeAnyOmittedSeatIsRemoved() {
        var grid = service.create(new CreateHallRequest("Auditorium", null, true, 1, 2, null, null));
        var first = new SeatEditItem(20L, "A1", "A", 1, 1, 100, 100, 0, 12, 10, "Main Section");
        var sameId = new SeatEditItem(20L, "A2", "A", 1, 2, 120, 100, 0, 12, 10, "Main Section");
        var sameLabel = new SeatEditItem(21L, "a1", "A", 1, 2, 120, 100, 0, 12, 10, "Main Section");
        for (var duplicate : List.of(sameId, sameLabel)) {
            var request = new UpdateHallSeatsRequest(800, 600, List.of(first, duplicate), null, null);
            assertThatThrownBy(() -> service.updateSeats(grid.id(), request))
                    .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Duplicate seat");
        }
        verify(entityManager, never()).flush();
        assertThat(service.get(grid.id()).seats()).isEqualTo(grid.seats());
    }

    @Test
    void generalAdmissionStillHasOneSectionWithTheRequestedCapacity() {
        var hall = service.create(new CreateHallRequest("Field", null, false, null, null, null, 750));
        assertThat(hall.capacity()).isEqualTo(750);
        assertThat(hall.seats()).isEmpty();
        assertThat(hall.sections()).singleElement().satisfies(section -> {
            assertThat(section.bookingMode()).isEqualTo(SectionBookingMode.GENERAL_ADMISSION);
            assertThat(section.capacity()).isEqualTo(750);
        });
    }

    private static final SectionTiering TERRACE =
            new SectionTiering("TERRACE", "OUTDOOR", -180, 8, 12, Map.of("1", 12, "2", 20));

    private static SectionItem band(Long id, int capacity) {
        return new SectionItem(id, "Gallery", SectionBookingMode.GENERAL_ADMISSION, capacity, SectionShape.POLYGON,
                List.of(new PointItem(50, 220), new PointItem(150, 190), new PointItem(250, 220),
                        new PointItem(220, 265), new PointItem(150, 245), new PointItem(80, 265)),
                null, "#129279", "gallery", null, TERRACE);
    }

    private static UpdateHallSeatsRequest unnumbered(SectionItem section) {
        return new UpdateHallSeatsRequest(800, 600, List.of(), List.of(), List.of(section));
    }

    @Test
    void terraceCanReplaceAnUnbookedGridAndKeepsItsSectionIdWithoutInventingSeats() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 2, null, null));
        var result = service.updateSeats(1L, unnumbered(band(10L, 75)));
        assertThat(result.seated()).isTrue();
        assertThat(result.seats()).isEmpty();
        assertThat(result.capacity()).isEqualTo(75);
        assertThat(result.sections()).singleElement().satisfies(s -> {
            assertThat(s.id()).isEqualTo(10L);
            assertThat(s.bookingMode()).isEqualTo(SectionBookingMode.GENERAL_ADMISSION);
            assertThat(s.tiering()).isEqualTo(TERRACE);
        });
        var hall = halls.findById(1L).orElseThrow();
        assertThat(hall.getSections().getFirst().getTiering()).isNull();
        assertThat(result.stands()).singleElement().satisfies(stand -> {
            assertThat(stand.key()).isEqualTo(result.sections().getFirst().surfaceKey());
            assertThat(stand.tiering().mode()).isEqualTo("TIERED");
            assertThat(stand.steps()).isEqualTo(2);
        });
        assertThat(SeatMapObject.forHall(hall, false)).isEmpty();
        assertThat(SeatMapObject.forHall(hall, true)).containsExactly(
                new SeatMapObject.SeatingTiers(new SeatMapObject.TierData(Map.of("section:10", TERRACE))));
        verify(events).findByLayoutForUpdate(1L);
    }

    @Test
    void indoorTerraceKeepsItsRectangularFootprintAndSendsLevelsToThe3dViewer() {
        service.create(new CreateHallRequest("Auditorium", null, true, 1, 2, null, null));
        var levels = new SectionTiering("TERRACE", "INDOOR", 0, 8, 120, Map.of("1", 120, "2", 128, "3", 136));
        var footprint = List.of(new PointItem(40, 320), new PointItem(760, 320),
                new PointItem(760, 480), new PointItem(40, 480));
        var upper = new SectionItem(10L, "Upper gallery", SectionBookingMode.GENERAL_ADMISSION, 90,
                SectionShape.RECTANGLE, footprint, null, "#81263e", "upper", null, levels);
        var result = service.updateSeats(1L, unnumbered(upper));
        assertThat(result.seats()).isEmpty();
        assertThat(result.capacity()).isEqualTo(90);
        assertThat(result.sections()).singleElement().satisfies(section -> {
            assertThat(section.points()).isEqualTo(footprint);
            assertThat(section.tiering()).isEqualTo(levels);
            assertThat(section.bookingMode()).isEqualTo(SectionBookingMode.GENERAL_ADMISSION);
        });
        var hall = halls.findById(1L).orElseThrow();
        assertThat(SeatMapObject.forHall(hall, false)).isEmpty();
        assertThat(SeatMapObject.forHall(hall, true)).containsExactly(
                new SeatMapObject.SeatingTiers(new SeatMapObject.TierData(Map.of("section:10", levels))));
    }

    @Test
    void anEmptyDraftCannotEraseAnExistingCapacityOnlyTerrace() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        service.updateSeats(1L, unnumbered(band(10L, 75)));
        var empty = new UpdateHallSeatsRequest(800, 600, List.of(), List.of(), List.of());
        assertThatThrownBy(() -> service.updateSeats(1L, empty))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("existing terraces");
        assertThat(service.get(1L).capacity()).isEqualTo(75);
    }

    @Test
    void mixedLayoutDerivesTotalFromRealChairsAndTerraceCapacityOnly() {
        service.create(new CreateHallRequest("Theatre", null, true, null, null, null, null));
        service.getEntity(1L).gridFloor();
        var seated = new SectionItem(null, "Gallery", SectionBookingMode.SEATED, null, SectionShape.POLYGON,
                List.of(new PointItem(10, 10), new PointItem(160, 10), new PointItem(160, 100),
                        new PointItem(10, 100)), null, "#a53f34", "stalls", null, null, "@floor");
        var seat = new SeatEditItem(null, "A-01", "A", 1, 1, 50, 50, 0, 12, 10, "Gallery", "stalls");
        var result = service.updateSeats(1L, new UpdateHallSeatsRequest(800, 600, List.of(seat),
                List.of(), List.of(seated, band(null, 50))));
        assertThat(result.capacity()).isEqualTo(51);
        assertThat(result.seats()).hasSize(1);
        assertThat(result.sections()).hasSize(2);
        assertThat(result.sections().getFirst().surfaceKey()).isNull();
        assertThat(result.seats().getFirst().standKey()).isNull();
        verify(events).findByLayoutForUpdate(1L);
    }

    @Test
    void emptyPayloadNeedsAnExplicitValidTerraceAndCannotDeleteProtectedSeats() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        var ordinary = new SectionItem(10L, "Floor", SectionBookingMode.GENERAL_ADMISSION, 75,
                SectionShape.POLYGON, band(10L, 75).points(), null, null);
        var missing = new SectionItem(10L, "Gallery", SectionBookingMode.GENERAL_ADMISSION, 75,
                SectionShape.POLYGON, List.of(), null, null, "gallery", null, TERRACE);
        for (var invalid : List.of(ordinary, missing, band(10L, 0))) {
            assertThatThrownBy(() -> service.updateSeats(1L, unnumbered(invalid)))
                    .isInstanceOf(BusinessRuleException.class);
        }
        when(stock.protectedSeatIds(1L)).thenReturn(Set.of(20L));
        assertThatThrownBy(() -> service.updateSeats(1L, unnumbered(band(10L, 80))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("imported tickets");
        when(stock.protectedSeatIds(1L)).thenReturn(Set.of());
        when(bookedSeats.findBookedSeatIds(any())).thenReturn(List.of(20L));
        assertThatThrownBy(() -> service.updateSeats(1L, unnumbered(band(10L, 80))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("bookings");
        assertThat(service.get(1L).seats()).hasSize(1);
    }

    @Test
    void reducingOrConvertingAnExistingTerraceHonoursActiveReservationsPerEvent() {
        service.create(new CreateHallRequest("Theatre", null, true, 1, 1, null, null));
        service.updateSeats(1L, unnumbered(band(10L, 100)));
        var current = proxy(HallLayoutRepository.GaCapacity.class);
        when(current.getId()).thenReturn(10L);
        when(current.getCapacity()).thenReturn(100);
        when(halls.findGaCapacities(1L)).thenReturn(List.of(current));
        var first = new Event();
        first.setId(100L);
        var second = new Event();
        second.setId(101L);
        when(events.findByLayoutForUpdate(1L)).thenReturn(List.of(first, second));
        when(bookings.sumConfirmedQuantityBySection(100L, 10L)).thenReturn(45L);
        when(bookings.sumReservedQuantityBySection(100L, 10L, clock.instant())).thenReturn(5L);
        when(bookings.sumConfirmedQuantityBySection(101L, 10L)).thenReturn(40L);

        service.updateSeats(1L, unnumbered(band(10L, 100)));
        verify(events, times(2)).findByLayoutForUpdate(1L);
        verifyNoInteractions(bookings);
        assertThatThrownBy(() -> service.updateSeats(1L, unnumbered(band(10L, 49))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("50 booked or held");
        var seated = new SectionItem(10L, "Gallery", SectionBookingMode.SEATED,
                null, SectionShape.POLYGON, band(10L, 100).points(), null, null);
        assertThatThrownBy(() -> service.updateSeats(1L, unnumbered(seated)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("50 booked or held");
        assertThat(service.updateSeats(1L, unnumbered(band(10L, 50))).capacity()).isEqualTo(50);
    }
}
