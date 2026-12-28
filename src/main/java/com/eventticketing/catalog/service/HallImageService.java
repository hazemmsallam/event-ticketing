package com.eventticketing.catalog.service;

import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.UpdateHallImagesRequest;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.regex.Pattern;

@Service
public class HallImageService {
    // Only the canonical, host-independent paths generated from UploadController filenames.
    private static final Pattern UPLOAD = Pattern.compile("/uploads/([a-f0-9]{32}\\.(?:jpg|png|webp|gif))");

    private final HallLayoutRepository halls;
    private final Path directory;

    public HallImageService(HallLayoutRepository halls, @Value("${app.uploads.directory:./uploads}") String directory) {
        this.halls = halls;
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    @Transactional
    public HallResponse updateImages(Long id, UpdateHallImagesRequest request) {
        var urls = request.imageUrls();
        if (urls == null || urls.size() > UpdateHallImagesRequest.MAX_IMAGES) {
            throw new BusinessRuleException("Provide up to 10 hall photos.");
        }
        var ordered = new LinkedHashSet<String>();
        for (String url : urls) {
            if (url == null || !ordered.add(url)) {
                throw new BusinessRuleException("Each hall photo must be specified once.");
            }
            var match = UPLOAD.matcher(url);
            if (!match.matches() || !Files.isRegularFile(directory.resolve(match.group(1)), LinkOption.NOFOLLOW_LINKS)) {
                throw new BusinessRuleException("Choose an existing uploaded image for each hall photo.");
            }
        }
        var hall = halls.findByIdForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Hall", id));
        if (!hall.isOriginalLayout()) {
            throw new BusinessRuleException("Edit photos on the main hall. All layouts share its gallery.");
        }
        hall.setImageUrls(new ArrayList<>(ordered));
        return HallResponse.from(hall);
    }
}
