package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.Hall;
import com.eventticketing.catalog.dto.VenueAppearance;
import com.eventticketing.catalog.dto.VenueAppearanceResponse;
import com.eventticketing.catalog.repository.EventRepository;
import com.eventticketing.catalog.repository.HallRepository;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VenueAppearanceService {
    private final HallRepository halls;
    private final EventRepository events;

    public VenueAppearanceService(HallRepository halls, EventRepository events) {
        this.halls = halls;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public VenueAppearanceResponse layout(Long id) {
        return describe(layout(id, false));
    }

    @Transactional
    public VenueAppearanceResponse setLayout(Long id, VenueAppearance settings) {
        Hall layout = layout(id, true);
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

    private Hall layout(Long id, boolean lock) {
        Hall hall = (lock ? halls.findByIdForUpdate(id) : halls.findById(id))
                .orElseThrow(() -> ResourceNotFoundException.of("Hall", id));
        requireSeated(hall);
        return hall;
    }

    private Event event(Long id, boolean lock) {
        Event event = (lock ? events.findByIdForUpdate(id) : events.findById(id))
                .orElseThrow(() -> ResourceNotFoundException.of("Event", id));
        requireSeated(event.getHall());
        return event;
    }

    private static void requireSeated(Hall hall) {
        if (!hall.isSeated()) throw new BusinessRuleException("Appearance requires a seated layout.");
    }

    private static VenueAppearanceResponse describe(Hall layout) {
        return new VenueAppearanceResponse(layout.getAppearance(), null, layout.getId(), layout.getLayoutName());
    }

    private static VenueAppearanceResponse describe(Event event) {
        Hall layout = event.getHall();
        return new VenueAppearanceResponse(event.getAppearance(), layout.getAppearance(), layout.getId(), event.getName());
    }
}
