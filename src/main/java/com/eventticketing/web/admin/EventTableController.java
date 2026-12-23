package com.eventticketing.web.admin;

import com.eventticketing.catalog.dto.SetTableOffersRequest;
import com.eventticketing.catalog.dto.TableOffer;
import com.eventticketing.catalog.service.EventService;
import com.eventticketing.common.exception.UnauthorizedException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/admin/events/{eventId}/tables")
public class EventTableController {
    private final EventService service;
    private final String key;

    public EventTableController(EventService service, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.service = service;
        this.key = key;
    }

    @ModelAttribute
    void authorize(@RequestHeader(value = "X-Admin-Key", required = false) String provided,
                   HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (!AdminAccess.allowed(key, provided)) throw new UnauthorizedException("Administrator access required.");
    }

    @GetMapping
    public List<TableOffer> list(@PathVariable Long eventId) {
        return service.tables(eventId);
    }

    @PutMapping
    public List<TableOffer> replace(@PathVariable Long eventId, @Valid @RequestBody SetTableOffersRequest request) {
        return service.setTables(eventId, request);
    }
}
