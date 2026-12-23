package com.eventticketing.common.upload;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;

@RestController
public class HallVideoStreamController {
    private final HallVideoStorage files;

    public HallVideoStreamController(HallVideoStorage files) {
        this.files = files;
    }

    @GetMapping("/uploads/{fileId:[a-f0-9]{32}}.mp4")
    public void serve(@PathVariable String fileId, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        long size = files.size(fileId);
        if (size <= 0) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        response.setHeader("X-Content-Type-Options", "nosniff");
        long start = 0;
        long end = size - 1;
        var ranges = Collections.list(request.getHeaders(HttpHeaders.RANGE));
        if (!ranges.isEmpty()) {
            try {
                String value = ranges.getFirst().trim();
                if (ranges.size() != 1 || value.contains(",")) throw new IllegalArgumentException();
                var parsed = HttpRange.parseRanges(value);
                if (parsed.size() != 1) throw new IllegalArgumentException();
                start = parsed.getFirst().getRangeStart(size);
                end = parsed.getFirst().getRangeEnd(size);
                if (start < 0 || start > end || start >= size) throw new IllegalArgumentException();
            } catch (IllegalArgumentException ex) {
                response.setStatus(HttpServletResponse.SC_REQUESTED_RANGE_NOT_SATISFIABLE);
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + size);
                return;
            }
            response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
            response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + size);
        }
        response.setContentType("video/mp4");
        response.setContentLengthLong(end - start + 1);
        if (!"HEAD".equals(request.getMethod())) {
            files.write(fileId, start, end - start + 1, response.getOutputStream());
        }
    }
}
