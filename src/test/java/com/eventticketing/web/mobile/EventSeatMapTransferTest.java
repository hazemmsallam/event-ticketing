package com.eventticketing.web.mobile;

import com.eventticketing.catalog.domain.SectionBookingMode;
import com.eventticketing.catalog.service.EventService;
import com.eventticketing.common.config.EtagConfig;
import com.eventticketing.reservation.domain.SeatAvailabilityStatus;
import com.eventticketing.reservation.dto.EventSeatMapResponse;
import com.eventticketing.reservation.dto.SeatAvailabilityResponse;
import com.eventticketing.reservation.dto.SectionAvailabilityResponse;
import com.eventticketing.reservation.service.ReservationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.stream.LongStream;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** What a phone really downloads, through the embedded server and its settings. No database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = EventSeatMapTransferTest.App.class)
class EventSeatMapTransferTest {

    @Configuration
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
            FlywayAutoConfiguration.class})
    @Import({EventBrowseController.class, EtagConfig.class})
    static class App {
    }

    private static final int SEATS = 2000;

    @LocalServerPort
    private int port;
    @MockitoBean
    private EventService events;
    @MockitoBean
    private ReservationService reservations;
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        firstSeat(SeatAvailabilityStatus.AVAILABLE);
    }

    private void firstSeat(SeatAvailabilityStatus status) {
        List<SeatAvailabilityResponse> seats = LongStream.rangeClosed(1, SEATS)
                .mapToObj(id -> new SeatAvailabilityResponse(id, "B1-" + id, "B1", 1, (int) id, (int) id * 6, 40, 0,
                        6, 6, "First Class", 1L, new BigDecimal("15.00"),
                        id == 1 ? status : SeatAvailabilityStatus.AVAILABLE, false, false))
                .toList();
        SectionAvailabilityResponse section = new SectionAvailabilityResponse(1L, "First Class",
                SectionBookingMode.SEATED, new BigDecimal("15.00"), BigDecimal.ONE, SEATS,
                status == SeatAvailabilityStatus.AVAILABLE ? SEATS : SEATS - 1, 0, 0, null, List.of(), "#1b568f", 0, 0);
        var snapshot = new EventSeatMapResponse(7L, 11L, "Stadium", true, 4224, 3040,
                SEATS, SEATS, 0, 0, seats, List.of(), List.of(section), List.of(), 10, true, "GOLD-GOLD", 0);
        when(reservations.getSeatMap(7L)).thenReturn(snapshot);
        when(reservations.getPriceSummary(7L)).thenReturn(snapshot.withoutSeats());
    }

    private HttpResponse<byte[]> get(String query, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/events/7/seats" + query));
        if (headers.length > 0) request.headers(headers);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void pricesTravelWithoutSeatsOnlyWhenAsked() throws Exception {
        for (String query : List.of("", "?seats=true")) {
            JsonNode full = json.readTree(get(query).body());
            assertThat(full.get("seats")).hasSize(SEATS);
            assertThat(full.get("layoutObjects").isArray()).isTrue();
        }
        HttpResponse<byte[]> answer = get("?seats=false");
        JsonNode prices = json.readTree(answer.body());
        // Present and null, unlike the empty list of a hall that has no seats.
        assertThat(prices.has("seats") && prices.get("seats").isNull()).isTrue();
        assertThat(prices.has("layoutObjects") && prices.get("layoutObjects").isNull()).isTrue();
        assertThat(prices.at("/sections/0/available").asInt()).isEqualTo(SEATS);
        assertThat(prices.at("/sections/0/serviceFeePerTicket").asInt()).isEqualTo(1);
        assertThat(prices.get("maxTicketsPerBooking").asInt()).isEqualTo(10);
        assertThat(prices.get("viewerUrl").asText()).isEqualTo("/viewer/v1/index.html");
        assertThat(answer.body().length).isLessThan(2048);
    }

    @Test
    void aStadiumTravelsCompressed() throws Exception {
        byte[] plain = get("").body();
        HttpResponse<byte[]> packed = get("", "Accept-Encoding", "gzip");
        assertThat(packed.headers().firstValue("Content-Encoding")).hasValue("gzip");
        assertThat(packed.body().length).isLessThan(plain.length / 8);
        try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(packed.body()))) {
            assertThat(input.readAllBytes()).isEqualTo(plain);
        }
    }

    @Test
    void anUnchangedPollCarriesNothingAndAnySaleIsSeen() throws Exception {
        String[] gzip = {"Accept-Encoding", "gzip"};
        String tag = get("", gzip).headers().firstValue("ETag").orElseThrow();
        String prices = get("?seats=false").headers().firstValue("ETag").orElseThrow();
        assertThat(tag).startsWith("W/\"").isNotEqualTo(prices);

        HttpResponse<byte[]> unchanged = get("", "Accept-Encoding", "gzip", "If-None-Match", tag);
        assertThat(unchanged.statusCode()).isEqualTo(304);
        assertThat(unchanged.body()).isEmpty();

        firstSeat(SeatAvailabilityStatus.BOOKED);
        HttpResponse<byte[]> sold = get("", "If-None-Match", tag);
        assertThat(sold.statusCode()).isEqualTo(200);
        assertThat(json.readTree(sold.body()).at("/seats/0/status").asText()).isEqualTo("BOOKED");
        assertThat(get("?seats=false", "If-None-Match", prices).statusCode()).isEqualTo(200);
    }
}
