package com.eventticketing.web.admin;

import com.eventticketing.reservation.service.BookingReportService;
import com.eventticketing.reservation.service.BookingReportService.Report;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class BookingReportController {
    private final BookingReportService service;
    private final String key;

    public BookingReportController(BookingReportService service, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.service = service;
        this.key = key;
    }

    @GetMapping("/api/admin/booking-report")
    public ResponseEntity<Report> report(@RequestHeader(value = "X-Admin-Key", required = false) String provided,
                                         @RequestParam(required = false) Long eventId,
                                         @RequestParam(required = false) Long bookingId,
                                         @RequestParam(required = false) String bookingStatus,
                                         @RequestParam(required = false) String paymentStatus,
                                         @RequestParam(defaultValue = "0") int page) {
        if (!AdminAccess.allowed(key, provided)) return ResponseEntity.status(403).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.report(eventId, bookingId, bookingStatus, paymentStatus, page));
    }
}
