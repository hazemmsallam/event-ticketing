package com.eventticketing.web.admin;

import com.eventticketing.common.exception.ApiError;
import com.eventticketing.reservation.service.AssignmentPreview;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** Simulate assignment against an unsaved hall draft without accessing bookings or inventory. */
@RestController
public class AssignmentPreviewController {
    private static final String PATH = "/api/halls/assignment-preview";

    @PostMapping(PATH)
    public ResponseEntity<AssignmentPreview.Result> preview(@Valid @RequestBody AssignmentPreview.Request draft) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(AssignmentPreview.preview(draft));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> invalidDraft() {
        return ResponseEntity.badRequest().body(new ApiError(Instant.now(), 400, "Bad Request",
                "Invalid assignment preview data.", PATH, List.of()));
    }
}
