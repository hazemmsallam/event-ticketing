package com.eventticketing.web.admin;

import com.eventticketing.common.exception.GlobalExceptionHandler;
import com.eventticketing.reservation.service.TicketInventoryService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TicketInventoryControllerTest {
    private static final String URL = "/api/admin/events/2/ticket-inventory";
    final TicketInventoryService inventory = mock(TicketInventoryService.class);
    final MockMultipartFile file = new MockMultipartFile("file","seats.xlsx",null,new byte[]{1});

    MockMvc api(String key) {
        return MockMvcBuilders.standaloneSetup(new TicketInventoryController(inventory,key))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void inventoryIsPrivateEvenWhenNoKeyIsConfigured() throws Exception {
        var mvc = api("server-key");
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL+"/template").header("X-Admin-Key","wrong")).andExpect(status().isUnauthorized());
        mvc.perform(multipart(URL+"/preview").file(file)).andExpect(status().isUnauthorized());
        mvc.perform(multipart(URL+"/confirm").file(file).param("previewToken","old").param("verified","true"))
                .andExpect(status().isUnauthorized());
        api("").perform(get(URL).header("X-Admin-Key","")).andExpect(status().isUnauthorized());
        verifyNoInteractions(inventory);
    }

    @Test
    void authorizedRequestsAreNotCachedAndVerificationMustBeExplicit() throws Exception {
        var mvc = api("server-key");
        when(inventory.inventory(2L)).thenReturn(new TicketInventoryService.Inventory(false,1,0,0,null,List.of("B9-1")));
        mvc.perform(get(URL).header("X-Admin-Key","server-key")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.missingLabels[0]").value("B9-1"));
        mvc.perform(multipart(URL+"/confirm").file(file).param("previewToken","abc").header("X-Admin-Key","server-key"));
        verify(inventory).confirm(2L,file.getBytes(),"abc",false);
    }
}
