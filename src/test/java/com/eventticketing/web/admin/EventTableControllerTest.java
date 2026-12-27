package com.eventticketing.web.admin;

import com.eventticketing.catalog.dto.SetTableOffersRequest;
import com.eventticketing.catalog.service.EventService;
import com.eventticketing.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EventTableControllerTest {
    private static final String URL = "/api/admin/events/2/tables";
    private final EventService events = mock(EventService.class);

    private MockMvc mvc(String key) {
        return MockMvcBuilders.standaloneSetup(new EventTableController(events, key))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void readingAndReplacingOverridesBothRequireTheAdminKey() throws Exception {
        var api = mvc("test-only");
        api.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc("").perform(get(URL).header("X-Admin-Key", "")).andExpect(status().isUnauthorized());
        api.perform(put(URL).header("X-Admin-Key", "wrong").contentType(MediaType.APPLICATION_JSON)
                .content("{\"tables\":[]}")).andExpect(status().isUnauthorized());
        verifyNoInteractions(events);
    }

    @Test
    void validatesPricesAndForwardsTheSelectedTableIdentity() throws Exception {
        var api = mvc("test-only");
        String payload = """
                {"tables":[{"tableId":9,"sellingMode":"WHOLE_TABLE","ticketMode":"PER_TABLE","price":87.50}]}
                """;
        api.perform(put(URL).header("X-Admin-Key", "test-only").contentType(MediaType.APPLICATION_JSON)
                .content(payload.replace("87.50", "-5"))).andExpect(status().isBadRequest());
        verifyNoInteractions(events);
        api.perform(put(URL).header("X-Admin-Key", "test-only").contentType(MediaType.APPLICATION_JSON)
                .content(payload)).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        verify(events).setTables(2L, new SetTableOffersRequest(List.of(
                new SetTableOffersRequest.Item(9L, "WHOLE_TABLE", "PER_TABLE", new BigDecimal("87.50")))));
    }
}
