package com.eventticketing.web.admin;

import com.eventticketing.catalog.dto.StadiumMedia;
import com.eventticketing.catalog.service.StadiumMediaService;
import com.eventticketing.common.exception.UnauthorizedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/admin/layouts/{id}/stadium-media")
public class StadiumMediaController {
    private final StadiumMediaService mediaService;
    private final String key;

    public StadiumMediaController(StadiumMediaService mediaService, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.mediaService = mediaService;
        this.key = key;
    }

    private void authorize(String supplied) {
        if (!AdminAccess.allowed(key, supplied)) throw new UnauthorizedException("Administrator access required.");
    }

    @GetMapping
    public StadiumMedia get(@PathVariable long id, @RequestHeader("X-Admin-Key") String supplied) {
        authorize(supplied);
        return mediaService.get(id);
    }

    @PutMapping
    public StadiumMedia save(@PathVariable long id, @RequestHeader("X-Admin-Key") String supplied,
                             @RequestBody StadiumMedia media) {
        authorize(supplied);
        return mediaService.save(id, media);
    }

    @PostMapping(consumes = "multipart/form-data")
    public StadiumMedia upload(@PathVariable long id, @RequestHeader("X-Admin-Key") String supplied,
                               @RequestPart("file") MultipartFile file, @RequestPart("images") List<String> images) {
        authorize(supplied);
        return mediaService.upload(id, file, images);
    }
}
