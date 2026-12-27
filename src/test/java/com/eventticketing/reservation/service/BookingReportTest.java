package com.eventticketing.reservation.service;

import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.web.admin.BookingReportController;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Clock;
import java.util.List;

import static java.math.BigDecimal.TEN;
import static java.math.BigDecimal.ONE;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookingReportTest {
    @Test
    void adminOnlyAndNeverCached() {
        var service = mock(BookingReportService.class);
        var api = new BookingReportController(service, "server-key");
        for (String key : new String[]{null, "", "wrong"}) {
            assertThat(api.report(key,null,null,null,null,0).getStatusCode().value()).isEqualTo(403);
        }
        assertThat(new BookingReportController(service,"").report("",null,null,null,null,0)
                .getStatusCode().value()).isEqualTo(403);
        verifyNoInteractions(service);
        var response = api.report("server-key",1L,2L,"CANCELLED","NOT_STARTED",2);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        verify(service).report(1L,2L,"CANCELLED","NOT_STARTED",2);
    }

    @Test
    void rejectsUnknownFiltersBeforeReadingDatabase() {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        var service = new BookingReportService(jdbc, Clock.systemUTC());
        assertThatThrownBy(() -> service.report(null,null,"PAID",null,0)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.report(null,null,null,"PENDING",0)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.report(null,null,null,null,-1)).isInstanceOf(BusinessRuleException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void identifiesDiscrepanciesWithoutFlaggingNormalUnpaidOrdersOrRefunds() {
        assertThat(BookingReportService.issue("CONFIRMED","SUCCEEDED",2,2,TEN,TEN)).isNull();
        for (String status : List.of("NOT_STARTED","FAILED","REFUNDED")) {
            assertThat(BookingReportService.issue("EXPIRED",status,2,0,TEN,null)).isNull();
        }
        assertThat(BookingReportService.issue("CONFIRMED","SUCCEEDED",2,1,TEN,TEN)).contains("ticket");
        assertThat(BookingReportService.issue("CONFIRMED","SUCCEEDED",2,2,TEN,ONE)).contains("amount");
        assertThat(BookingReportService.issue("CANCELLED","SUCCEEDED",2,0,TEN,TEN)).contains("disagree");
        assertThat(BookingReportService.issue("EXPIRED","INITIATED",2,0,TEN,TEN)).contains("Unresolved");
        assertThat(BookingReportService.issue("EXPIRED","NEEDS_REVIEW",2,0,TEN,TEN)).contains("review");
        assertThat(BookingReportService.issue("EXPIRED","REFUND_PENDING",2,0,TEN,TEN)).contains("Refund");
    }
}
