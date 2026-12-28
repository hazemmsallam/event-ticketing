package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.dto.StadiumMedia;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

@Service
public class StadiumMediaService {
    private final HallLayoutRepository halls;
    private final String uploads;

    public StadiumMediaService(HallLayoutRepository halls, @Value("${app.uploads.directory:./uploads}") String uploads) {
        this.halls = halls;
        this.uploads = uploads;
    }

    private HallLayout layout(long id, boolean write) {
        HallLayout hall = (write ? halls.findByIdForUpdate(id) : halls.findById(id))
                .orElseThrow(() -> ResourceNotFoundException.of("Layout", id));
        if (hall.getHallType() != HallType.STADIUM) throw new BusinessRuleException("Select a stadium layout.");
        return hall;
    }

    @Transactional(readOnly = true)
    public StadiumMedia get(long id) {
        var media = layout(id, false).getStadiumMedia();
        return media == null ? new StadiumMedia(List.of(), null) : media;
    }

    @Transactional
    public StadiumMedia save(long id,
                             StadiumMedia media) {
        var hall = layout(id, true);
        for (var encoded : media.images()) validate(encoded);
        if (media.uploaded() && (hall.getStadiumMedia() == null || !media.mp4Url().equals(hall.getStadiumMedia().mp4Url())))
            throw new BusinessRuleException("Upload the video for this layout.");
        hall.setStadiumMedia(media.images().isEmpty() && media.youtubeId() == null && media.mp4Url() == null ? null : media);
        return media;
    }

    // Unique immutable paths can also be referenced by a clone of this layout.
    @Transactional
    public StadiumMedia upload(long id,
                               MultipartFile file, List<String> images) {
        var hall = layout(id, true);
        if (file.getSize() < 16 || file.getSize() > 30L * 1024 * 1024)
            throw new BusinessRuleException("Choose an MP4 up to 30 MiB.");
        String name = "stadium-" + java.util.UUID.randomUUID().toString().replace("-", "") + ".mp4";
        var media = new StadiumMedia(images, null, "/uploads/" + name);
        for (var image : media.images()) validate(image);
        Path root = Path.of(uploads).toAbsolutePath().normalize(), dest = root.resolve(name);
        try (var input = new java.io.BufferedInputStream(file.getInputStream())) {
            input.mark(16);
            if (!HallVideoService.mp4Header(input.readNBytes(16), file.getSize()))
                throw new BusinessRuleException("Invalid MP4 header.");
            input.reset();
            Files.createDirectories(root);
            Files.copy(input, dest);
            hall.setStadiumMedia(media);
            return media;
        } catch (IOException ex) {
            throw new BusinessRuleException("Unable to save the stadium video.");
        }
    }

    private static void validate(String data) {
        var reader = ImageIO.getImageReadersByFormatName("JPEG").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(data)))) {
            reader.setInput(input);
            if (reader.getWidth(0) <= 800 && reader.getHeight(0) <= 450 && reader.read(0) != null) return;
        } catch (IOException | IllegalArgumentException ignored) {
            // Report one stable validation error for malformed images.
        } finally {
            reader.dispose();
        }
        throw new BusinessRuleException("Choose a valid JPEG up to 800 by 450 pixels.");
    }
}
