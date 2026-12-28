package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.dto.VenueAppearance;
import com.eventticketing.catalog.dto.VenueAppearanceResponse;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VenueAppearanceService {
    private final HallLayoutRepository halls;
    private final EventRepository events;

    public VenueAppearanceService(HallLayoutRepository halls, EventRepository events) {
        this.halls = halls;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public VenueAppearanceResponse layout(Long id) {
        return describe(layout(id, false));
    }

    @Transactional
    public VenueAppearanceResponse setLayout(Long id, VenueAppearance settings) {
        HallLayout layout = layout(id, true);
        layout.setAppearance(settings);
        return describe(layout);
    }

    @Transactional(readOnly = true)
    public VenueAppearanceResponse event(Long id) {
        return describe(event(id, false));
    }

    @Transactional
    public VenueAppearanceResponse setEvent(Long id, VenueAppearance settings) {
        Event event = event(id, true);
        event.setAppearance(settings);
        return describe(event);
    }

    private HallLayout layout(Long id, boolean lock) {
        HallLayout hall = (lock ? halls.findByIdForUpdate(id) : halls.findById(id))
                .orElseThrow(() -> ResourceNotFoundException.of("Hall", id));
        requireSeated(hall);
        return hall;
    }

    private Event event(Long id, boolean lock) {
        Event event = (lock ? events.findByIdForUpdate(id) : events.findById(id))
                .orElseThrow(() -> ResourceNotFoundException.of("Event", id));
        requireSeated(event.getLayout());
        return event;
    }

    private static void requireSeated(HallLayout hall) {
        if (!hall.isSeated()) throw new BusinessRuleException("Appearance requires a seated layout.");
    }

    private static VenueAppearanceResponse describe(HallLayout layout) {
        return new VenueAppearanceResponse(layout.getAppearance(), null, layout.getId(), layout.getLayoutName());
    }

    private static VenueAppearanceResponse describe(Event event) {
        HallLayout layout = event.getLayout();
        return new VenueAppearanceResponse(event.getAppearance(), layout.getAppearance(), layout.getId(), event.getName());
    }
}
