package com.eventticketing.web.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
public class BookingActivityController {
    private final BookingActivity activity;
    private final String key;

    public BookingActivityController(BookingActivity activity, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.activity = activity;
        this.key = key;
    }

    @GetMapping("/api/admin/booking-activity")
    public ResponseEntity<List<BookingActivity.Entry>> list(
            @RequestHeader(value = "X-Admin-Key", required = false) String provided) {
        if (!AdminAccess.allowed(key, provided)) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(activity.snapshot());
    }
}
