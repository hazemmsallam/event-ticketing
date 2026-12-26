package com.eventticketing.web.admin;

import com.eventticketing.catalog.dto.CreateHallRequest;
import com.eventticketing.catalog.dto.CreateHallLayoutRequest;
import com.eventticketing.catalog.dto.HallLayoutResponse;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.SurfaceResponse;
import com.eventticketing.catalog.dto.HallSummaryResponse;
import com.eventticketing.catalog.dto.UpdateHallImagesRequest;
import com.eventticketing.catalog.dto.UpdateHallRequest;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.catalog.dto.UpdateSeatLayoutRequest;
import com.eventticketing.catalog.service.HallImageService;
import com.eventticketing.catalog.service.HallService;
import com.eventticketing.catalog.domain.LayoutObjectType;
import com.eventticketing.common.exception.BusinessRuleException;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Admin: manage halls and their seat layouts. */
@RestController
@RequestMapping("/api/halls")
public class HallController {

    private final HallService hallService;
    private final HallImageService imageService;

    public HallController(HallService hallService, HallImageService imageService) {
        this.hallService = hallService;
        this.imageService = imageService;
    }

    @PostMapping
    public ResponseEntity<HallResponse> create(@Valid @RequestBody CreateHallRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(hallService.create(request));
    }

    @GetMapping
    public List<HallSummaryResponse> list() {
        return hallService.list();
    }

    @GetMapping("/{id}")
    public HallResponse get(@PathVariable Long id) {
        return hallService.get(id);
    }

    @GetMapping("/{id}/surfaces")
    public List<SurfaceResponse> surfaces(@PathVariable Long id) {
        return hallService.surfaces(id);
    }

    @GetMapping("/{id}/layouts")
    public List<HallLayoutResponse> layouts(@PathVariable Long id) {
        return hallService.layouts(id);
    }

    @PostMapping("/{id}/layouts")
    public ResponseEntity<HallLayoutResponse> newLayout(@PathVariable Long id,
                                                       @Valid @RequestBody CreateHallLayoutRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(hallService.createLayout(id, request, false));
    }

    @PostMapping("/{id}/layouts/clone")
    public ResponseEntity<HallLayoutResponse> cloneLayout(@PathVariable Long id,
                                                         @Valid @RequestBody CreateHallLayoutRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(hallService.createLayout(id, request, true));
    }

    @PutMapping("/{id}/layouts/default")
    public HallLayoutResponse setDefault(@PathVariable Long id) {
        return hallService.setDefaultLayout(id);
    }

    @PutMapping("/{id}")
    public HallResponse update(@PathVariable Long id, @Valid @RequestBody UpdateHallRequest request) {
        return hallService.update(id, request);
    }

    @PutMapping("/{id}/layout")
    public HallResponse updateLayout(@PathVariable Long id, @Valid @RequestBody UpdateSeatLayoutRequest request) {
        return hallService.updateLayout(id, request);
    }

    @PutMapping("/{id}/images")
    public HallResponse updateImages(@PathVariable Long id, @Valid @RequestBody UpdateHallImagesRequest request) {
        return imageService.updateImages(id, request);
    }

    @PutMapping("/{id}/seats")
    public HallResponse updateSeats(@PathVariable Long id, @Valid @RequestBody UpdateHallSeatsRequest request) {
        if (request.sections() != null && request.sections().stream()
                .anyMatch(section -> section.id() == null && section.surfaceKey() == null)) {
            throw new BusinessRuleException("Choose a surface or draw one before adding a section.");
        }
        if (request.layoutObjects() != null && request.layoutObjects().stream()
                .anyMatch(item -> item.id() == null && (item.objectType() == null || item.objectType() == LayoutObjectType.TABLE)
                        && (item.sectionKey() == null || item.sectionKey().isBlank()))) {
            throw new BusinessRuleException("Place the table in a section on a flat surface first.");
        }
        return hallService.updateSeats(id, request);
    }

    @DeleteMapping("/{id}/with-layouts")
    public ResponseEntity<Void> deleteVenue(@PathVariable Long id) {
        hallService.deleteVenue(id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        hallService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
