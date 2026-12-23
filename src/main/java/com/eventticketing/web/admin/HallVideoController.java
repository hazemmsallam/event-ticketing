package com.eventticketing.web.admin;

import com.eventticketing.catalog.dto.HallVideo;
import com.eventticketing.catalog.service.HallVideoService;
import com.eventticketing.common.exception.UnauthorizedException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/admin/halls/{id}/video")
public class HallVideoController {
    public record VideoResponse(HallVideo video) {}
    public record YouTubeRequest(String youtubeUrl) {}

    private final HallVideoService service;
    private final String key;

    public HallVideoController(HallVideoService service, @Value("${BOOKING_ADMIN_KEY:}") String key) {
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
    public VideoResponse get(@PathVariable long id) {
        return new VideoResponse(service.get(id));
    }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public VideoResponse youtube(@PathVariable long id, @RequestBody YouTubeRequest request) {
        return new VideoResponse(service.youtube(id, request.youtubeUrl()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public VideoResponse upload(@PathVariable long id, @RequestParam("file") MultipartFile file) {
        return new VideoResponse(service.upload(id, file));
    }

    @DeleteMapping
    public VideoResponse clear(@PathVariable long id) {
        service.clear(id);
        return new VideoResponse(null);
    }
}
