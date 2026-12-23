package com.eventticketing.web.admin;

import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.UnauthorizedException;
import com.eventticketing.reservation.service.TicketInventoryService;
import com.eventticketing.reservation.service.TicketInventoryService.Inventory;
import com.eventticketing.reservation.service.TicketInventoryService.Preview;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;

@RestController
@RequestMapping("/api/admin/events/{eventId}/ticket-inventory")
public class TicketInventoryController {
    private final TicketInventoryService service;
    private final String key;

    public TicketInventoryController(TicketInventoryService service, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.service = service;
        this.key = key;
    }

    @ModelAttribute
    void authorize(@RequestHeader(value = "X-Admin-Key", required = false) String provided,
                   HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (!AdminAccess.allowed(key, provided)) {
            throw new UnauthorizedException("Administrator access required.");
        }
    }

    @GetMapping
    public Inventory inventory(@PathVariable long eventId) {
        return service.inventory(eventId);
    }

    @GetMapping(value = "/template", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public byte[] template(@PathVariable long eventId) {
        return service.template(eventId);
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Preview preview(@PathVariable long eventId, @RequestParam MultipartFile file) {
        return service.preview(eventId, workbook(file));
    }

    @PostMapping(value = "/confirm", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Inventory confirm(@PathVariable long eventId, @RequestParam MultipartFile file,
                             @RequestParam String previewToken, @RequestParam(defaultValue = "false") boolean verified) {
        return service.confirm(eventId, workbook(file), previewToken, verified);
    }

    private static byte[] workbook(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > 3 * 1024 * 1024 || file.getOriginalFilename() == null
                || !file.getOriginalFilename().toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw new BusinessRuleException("Choose a nonempty .xlsx file up to 3 MB.");
        }
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new BusinessRuleException("Unable to read the workbook.");
        }
    }
}
