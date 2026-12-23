package com.eventticketing.web.admin;

import com.eventticketing.catalog.dto.VenueAppearance;
import com.eventticketing.catalog.dto.VenueAppearanceResponse;
import com.eventticketing.catalog.service.VenueAppearanceService;
import com.eventticketing.common.exception.ApiError;
import com.eventticketing.common.exception.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
public class VenueAppearanceController {
    private static final String LAYOUT = "/api/halls/{id}/appearance";
    private static final String EVENT = "/api/events/{id}/appearance";
    private final VenueAppearanceService service;
    private final String key;

    public VenueAppearanceController(VenueAppearanceService service, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.service = service;
        this.key = key;
    }

    @ModelAttribute
    void authorize(@RequestHeader(value = "X-Admin-Key", required = false) String provided,
                   HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (!AdminAccess.allowed(key, provided)) throw new UnauthorizedException("Administrator access required.");
    }

    @GetMapping(LAYOUT)
    public VenueAppearanceResponse layout(@PathVariable Long id) {
        return service.layout(id);
    }

    @PutMapping(LAYOUT)
    public VenueAppearanceResponse updateLayout(@PathVariable Long id, @RequestBody VenueAppearance profile) {
        return service.setLayout(id, profile);
    }

    @DeleteMapping(LAYOUT)
    public VenueAppearanceResponse resetLayout(@PathVariable Long id) {
        return service.setLayout(id, null);
    }

    @GetMapping(EVENT)
    public VenueAppearanceResponse event(@PathVariable Long id) {
        return service.event(id);
    }

    @PutMapping(EVENT)
    public VenueAppearanceResponse updateEvent(@PathVariable Long id, @RequestBody VenueAppearance profile) {
        return service.setEvent(id, profile);
    }

    @DeleteMapping(EVENT)
    public VenueAppearanceResponse resetEvent(@PathVariable Long id) {
        return service.setEvent(id, null);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> invalidProfile(HttpServletRequest request) {
        return ResponseEntity.badRequest().body(new ApiError(Instant.now(), 400, "Bad Request",
                "Supply all five appearance presets and an integer intensity from 50 to 150.",
                request.getRequestURI(), List.of()));
    }
}
