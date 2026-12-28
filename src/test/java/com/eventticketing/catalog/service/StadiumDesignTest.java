package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.ArchitectureTemplate;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.domain.SectionShape;
import com.eventticketing.catalog.dto.CreateHallLayoutRequest;
import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.HallLayoutResponse;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.SeatEditItem;
import com.eventticketing.catalog.dto.SeatMapObject;
import com.eventticketing.catalog.dto.SectionItem;
import com.eventticketing.catalog.dto.SectionTiering;
import com.eventticketing.catalog.dto.StadiumDesign;
import com.eventticketing.catalog.dto.StandItem;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.repository.EventPricingRepository;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.BookingSeatRepository;
import com.eventticketing.reservation.repository.SeatTicketStockRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** The choices of the stadium builder: what the server accepts, keeps, copies and forgets. */
class StadiumDesignTest {
    private static final String JSON = """
            {"version":1,"shape":"round","track":true,
             "sides":{"n":{"blocks":8,"tiers":2,"rows":12,"roof":true},"e":{"blocks":5,"tiers":1,"rows":10,"roof":false},
                      "s":{"blocks":14,"tiers":3,"rows":20,"roof":true},"w":{"blocks":1,"tiers":0,"rows":4,"roof":false}},
             "kinds":{"n":"seats","ne":"ga"},"blocks":{"n-0-3":"vip","ws-1-0":"none"},
             "widths":{"n-0-3":"wide"},"cuts":{"e-0-1":"half","s-2-13":"up"},"colors":{"corner":"#b8668c"}}
            """;

    private final ObjectMapper json = new ObjectMapper();
    private final HallLayoutRepository halls = proxy(HallLayoutRepository.class);
    private final HallService service = new HallService(halls, proxy(EventPricingRepository.class),
            proxy(EventRepository.class), new com.eventticketing.reservation.service.LayoutSalesAdapter(
                    proxy(BookingRepository.class), proxy(BookingSeatRepository.class), proxy(SeatTicketStockRepository.class),
                    new ReservationProperties(null, 10, null)), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    private static <T> T proxy(Class<T> type) {
        return mock(type, withSettings().mockMaker(MockMakers.PROXY));
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "entityManager", proxy(EntityManager.class));
        for (String code : List.of("CUSTOM", "STADIUM", "CUSTOM_STADIUM")) {
            var template = new ArchitectureTemplate();
            ReflectionTestUtils.setField(template, "code", code);
            ReflectionTestUtils.setField(template, "rendererKey", code.toLowerCase().replace('_', '-'));
            ReflectionTestUtils.setField(template, "rendererVersion", 1);
            template.setEnabled(true);
            template.getHallTypes().add(HallType.STADIUM);
            when(halls.lockTemplate(code)).thenReturn(Optional.of(template));
        }
        when(halls.save(any(HallLayout.class))).thenAnswer(call -> {
            HallLayout hall = call.getArgument(0);
            hall.setId(1L);
            when(halls.findByIdForUpdate(1L)).thenReturn(Optional.of(hall));
            when(halls.findById(1L)).thenReturn(Optional.of(hall));
            when(halls.findVenueId(1L)).thenReturn(Optional.of(1L));
            return hall;
        });
        service.create(new CreateHallRequest("Stadium", null, true, null, null, null, null, HallType.STADIUM));
    }

    private StadiumDesign design() throws Exception {
        return json.readValue(JSON, StadiumDesign.class);
    }

    private static UpdateHallSeatsRequest save(String template, StadiumDesign design) {
        return new UpdateHallSeatsRequest(3000, 2400, List.of(), null, null, null, null, null, null, template, design);
    }

    /** One block on a stand of its own, 200 wide. Without a number of places it has numbered seats. */
    private static SectionItem block(Long id, String key, int x, Integer places) {
        return new SectionItem(id, key, places == null ? SectionBookingMode.SEATED : SectionBookingMode.GENERAL_ADMISSION,
                places, SectionShape.POLYGON, List.of(new PointItem(x, 100), new PointItem(x + 200, 100),
                        new PointItem(x + 200, 300), new PointItem(x, 300)), null, "#334455", key, null, null, key);
    }

    private static UpdateHallSeatsRequest save(String template, StadiumDesign design, List<SeatEditItem> seats,
                                               SectionItem... blocks) {
        var steps = new SectionTiering("TIERED", "OUTDOOR", 0, 7, 25, Map.of("1", 25, "2", 32));
        return new UpdateHallSeatsRequest(3000, 2400, seats, List.of(), List.of(blocks), null, null, null,
                java.util.Arrays.stream(blocks).map(b -> new StandItem(b.surfaceKey(), b.name(), b.points(), steps, null, 2)).toList(),
                template, design);
    }

    @Test
    void standingPlacesMayBeAllThatIsLeftOfABuiltStadium() throws Exception {
        var design = design();
        service.updateSeats(1L, save("CUSTOM_STADIUM", design, List.of(new SeatEditItem(null, "101-A-1", "101-A", 1, 1,
                150, 150, 0, 6, 6, "seats", "seats", null, null, null, "seats")),
                block(null, "seats", 100, null), block(null, "standing", 500, 80)));
        var hall = halls.findById(1L).orElseThrow();
        hall.getSeats().getFirst().setId(20L);
        hall.getSections().get(0).setId(10L);
        hall.getSections().get(1).setId(11L);
        // Seats that are missing by mistake: their block is still there, or it is not a built stadium.
        for (var mistake : List.of(
                save("CUSTOM_STADIUM", design, List.of(), block(10L, "seats", 100, null), block(11L, "standing", 500, 80)),
                save("CUSTOM", null, List.of(), block(11L, "standing", 500, 80)))) {
            assertThatThrownBy(() -> service.updateSeats(1L, mistake)).isInstanceOf(BusinessRuleException.class)
                    .hasMessage("An empty layout cannot replace existing seats.");
        }
        var saved = service.updateSeats(1L, save("CUSTOM_STADIUM", design, List.of(), block(11L, "standing", 500, 80)));
        assertThat(saved.seats()).isEmpty();
        assertThat(saved.sections()).extracting(s -> s.id()).containsExactly(11L);
        assertThat(saved.capacity()).isEqualTo(80);
    }

    @Test
    void choicesAreReadBackAsTheyWereSaved() throws Exception {
        var design = design();
        assertThat(design.sides().get("s")).isEqualTo(new StadiumDesign.Side(14, 3, 20, true));
        assertThat(design.cuts()).isEqualTo(Map.of("e-0-1", "half", "s-2-13", "up"));
        assertThat(json.readTree(json.writeValueAsString(design))).isEqualTo(json.readTree(JSON));
        assertThat(json.readValue(json.writeValueAsString(design), StadiumDesign.class)).isEqualTo(design);
        // Choices that were left out are the plain ones.
        var plain = json.readValue(JSON.replaceAll("(?s),\\s*\"kinds\".*", "}"), StadiumDesign.class);
        assertThat(plain.blocks()).isEmpty();
        assertThat(plain.colors()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"version\":1=>\"version\":2", "\"round\"=>\"square\"", "\"blocks\":14=>\"blocks\":15", "\"tiers\":3=>\"tiers\":4",
            "\"rows\":20=>\"rows\":21", "\"rows\":4,=>\"rows\":3,", "\"w\":{=>\"x\":{", "\"ne\":\"ga\"=>\"ne\":\"standing\"",
            "\"n-0-3\":\"vip\"=>\"n-3-3\":\"vip\"", "\"s-2-13\"=>\"s-2-14\"", "\"wide\"=>\"huge\"", "\"half\"=>\"top\"",
            "\"#b8668c\"=>\"red\"", "\"corner\"=>\"roof\""})
    void anythingTheBuilderCannotMakeIsRefused(String change) {
        String[] swap = change.split("=>");
        assertThat(JSON).contains(swap[0]);
        assertThatThrownBy(() -> json.readValue(JSON.replace(swap[0], swap[1]), StadiumDesign.class))
                .rootCause().hasMessage("Invalid stadium design.");
    }

    @Test
    void aBuiltStadiumNeedsItsChoicesAndAnotherTemplateForgetsThem() throws Exception {
        assertThatThrownBy(() -> service.updateSeats(1L, save("CUSTOM_STADIUM", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Build the stadium first");
        var saved = service.updateSeats(1L, save("CUSTOM_STADIUM", design()));
        assertThat(saved.architectureTemplate()).isEqualTo("CUSTOM_STADIUM");
        assertThat(saved.stadiumDesign()).isEqualTo(design());
        // An older editor does not send them. It must not take the building away.
        assertThat(service.updateSeats(1L, save("CUSTOM_STADIUM", null)).stadiumDesign()).isEqualTo(design());
        assertThat(service.updateSeats(1L, save(null, null)).stadiumDesign()).isEqualTo(design());
        var hall = halls.findById(1L).orElseThrow();
        var data = ((SeatMapObject.SeatingTiers) SeatMapObject.forHall(hall, true).getFirst()).viewerData();
        assertThat(data.rendererKey()).isEqualTo("custom-stadium");
        assertThat(data.stadiumDesign()).isEqualTo(design());
        assertThat(service.updateSeats(1L, save("STADIUM", design())).stadiumDesign()).isNull();
    }

    @Test
    void aCopyKeepsTheBuildingAndAnEmptyLayoutStartsWithoutOne() throws Exception {
        service.updateSeats(1L, save("CUSTOM_STADIUM", design()));
        var made = new HallLayout[1];
        when(halls.saveAndFlush(any(HallLayout.class))).thenAnswer(call -> {
            made[0] = call.getArgument(0);
            made[0].setId(2L);
            return made[0];
        });
        when(halls.countLayoutName(anyLong(), anyString())).thenReturn(0L);
        when(halls.listLayouts(1L)).thenReturn(List.of(new HallLayoutResponse(2L, 1L, "Second", false, 0, 0L, 0L, false)));
        service.createLayout(1L, new CreateHallLayoutRequest("Second", false), true);
        assertThat(made[0].getArchitectureTemplate()).isEqualTo("CUSTOM_STADIUM");
        assertThat(made[0].getStadiumDesign()).isEqualTo(design());
        service.createLayout(1L, new CreateHallLayoutRequest("Second", false), false);
        assertThat(made[0].getArchitectureTemplate()).isEqualTo("CUSTOM");
        assertThat(made[0].getStadiumDesign()).isNull();
    }
}
