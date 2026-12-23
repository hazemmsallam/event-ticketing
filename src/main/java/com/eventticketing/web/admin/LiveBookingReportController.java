package com.eventticketing.web.admin;

import com.eventticketing.reservation.service.LiveBookingReportService;
import com.eventticketing.reservation.service.LiveBookingReportService.Snapshot;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LiveBookingReportController {
    private final LiveBookingReportService service;
    private final String key;

    public LiveBookingReportController(LiveBookingReportService service, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.service = service;
        this.key = key;
    }

    @GetMapping("/api/admin/booking-report/live/{eventId}")
    public ResponseEntity<Snapshot> live(@RequestHeader(value = "X-Admin-Key", required = false) String provided,
                                         @PathVariable Long eventId) {
        if (!AdminAccess.allowed(key, provided)) return ResponseEntity.status(403).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.live(eventId));
    }
}
