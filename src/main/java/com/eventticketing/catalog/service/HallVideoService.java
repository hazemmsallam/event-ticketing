package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.HallLayout.VideoRef;
import com.eventticketing.catalog.dto.HallVideo;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.common.upload.HallVideoStorage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class HallVideoService {
    private static final long MAX_BYTES = 30L * 1024 * 1024;
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Set<String> YOUTUBE = Set.of("youtube.com", "www.youtube.com", "m.youtube.com",
            "music.youtube.com");
    private static final String INVALID_LINK = "Enter a YouTube link to a single video.";
    private final HallLayoutRepository halls;
    private final HallVideoStorage files;

    public HallVideoService(HallLayoutRepository halls, HallVideoStorage files) {
        this.halls = halls;
        this.files = files;
    }

    @Transactional(readOnly = true)
    public HallVideo get(long hallId) {
        return HallVideo.from(halls.findById(hallId)
                .orElseThrow(() -> ResourceNotFoundException.of("Hall", hallId)).venue().getVideoRef());
    }

    @Transactional
    public HallVideo youtube(long hallId, String url) {
        String videoId = youtubeId(url);
        HallLayout hall = removeCurrent(hallId);
        hall.setVideoRef(new VideoRef(VideoRef.Type.YOUTUBE, videoId));
        return HallVideo.from(hall.getVideoRef());
    }

    @Transactional
    public HallVideo upload(long hallId, MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw new BusinessRuleException("Choose a nonempty MP4 video up to 30 MiB.");
        }
        String name = file.getOriginalFilename();
        String type = file.getContentType();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".mp4")
                || !("video/mp4".equalsIgnoreCase(type) || "application/octet-stream".equalsIgnoreCase(type))) {
            throw new BusinessRuleException("Choose an MP4 video.");
        }
        try (var input = new BufferedInputStream(file.getInputStream())) {
            input.mark(16);
            byte[] header = input.readNBytes(16);
            if (!mp4Header(header, file.getSize())) throw new BusinessRuleException("Invalid MP4 header.");
            input.reset();
            HallLayout hall = removeCurrent(hallId);
            String fileId = files.store(hallId, input, file.getSize());
            hall.setVideoRef(new VideoRef(VideoRef.Type.SERVICE, fileId));
            return HallVideo.from(hall.getVideoRef());
        } catch (IOException ex) {
            throw new BusinessRuleException("Unable to read the complete video. Upload it again.");
        }
    }

    @Transactional
    public void clear(long hallId) {
        removeCurrent(hallId);
    }

    // The hall lock serializes replacements. File deletions and inserts share the hall transaction.
    private HallLayout removeCurrent(long hallId) {
        HallLayout hall = halls.findByIdForUpdate(hallId)
                .orElseThrow(() -> ResourceNotFoundException.of("Hall", hallId));
        if (!hall.isOriginalLayout()) {
            throw new BusinessRuleException("Edit the video on the main hall. All layouts share its video.");
        }
        VideoRef previous = hall.getVideoRef();
        if (previous != null && previous.type() == VideoRef.Type.SERVICE) files.delete(previous.id());
        hall.setVideoRef(null);
        return hall;
    }

    public static boolean mp4Header(byte[] header, long size) {
        if (header.length < 16) return false;
        int boxSize = ByteBuffer.wrap(header).getInt();
        if (boxSize < 16 || boxSize > size || !"ftyp".equals(new String(header, 4, 4, StandardCharsets.US_ASCII))) {
            return false;
        }
        // QuickTime and still-image containers also use ftyp, so check the major brand.
        String brand = new String(header, 8, 4, StandardCharsets.US_ASCII);
        return brand.matches("iso[m2-9]|mp4[12v]|avc1|hvc1|hev1|dash|M4V |MSNV|cmf[cs]");
    }

    /** Extract just the ID. No network requests or user-supplied embed URLs. */
    static String youtubeId(String url) {
        if (url == null || url.length() > 2048) throw new BusinessRuleException(INVALID_LINK);
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException ex) {
            throw new BusinessRuleException(INVALID_LINK);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || !uri.getHost().equalsIgnoreCase(uri.getRawAuthority())) {
            throw new BusinessRuleException(INVALID_LINK);
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getRawPath();
        if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        String id = null;
        if (host.equals("youtu.be") || host.equals("www.youtu.be")) {
            if (path.startsWith("/")) id = path.substring(1);
        } else if (YOUTUBE.contains(host) && path.equals("/watch") && uri.getRawQuery() != null) {
            for (String param : uri.getRawQuery().split("&")) {
                if (!param.startsWith("v=")) continue;
                if (id != null) throw new BusinessRuleException(INVALID_LINK);
                id = param.substring(2);
            }
        } else if ((YOUTUBE.contains(host) && path.matches("/(embed|shorts|live)/[^/]+"))
                || ((host.equals("youtube-nocookie.com") || host.equals("www.youtube-nocookie.com"))
                    && path.startsWith("/embed/"))) {
            id = path.substring(path.indexOf('/', 1) + 1);
        }
        if (id == null || !VIDEO_ID.matcher(id).matches()) throw new BusinessRuleException(INVALID_LINK);
        return id;
    }
}
