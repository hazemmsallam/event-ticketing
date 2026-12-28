package com.eventticketing.web.admin;

import com.eventticketing.common.exception.UnauthorizedException;
import com.eventticketing.reservation.service.SeatBlockService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/events/{id}/seat-blocks")
public class SeatBlockController {
    private final SeatBlockService service;
    private final String key;

    public SeatBlockController(SeatBlockService service, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.service = service;
        this.key = key;
    }

    private void authorize(String supplied) {
        if (!AdminAccess.allowed(key, supplied)) throw new UnauthorizedException("Administrator access required.");
    }

    @GetMapping
    public SeatBlockService.Plan list(@PathVariable Long id,
                                     @RequestHeader(value="X-Admin-Key", required=false) String supplied) {
        authorize(supplied);
        return service.list(id);
    }

    @PutMapping
    public int update(@PathVariable Long id, @RequestHeader(value="X-Admin-Key",required=false) String supplied,
                      @RequestBody SeatBlockService.Change change) {
        authorize(supplied);
        return service.update(id, change);
    }
}
