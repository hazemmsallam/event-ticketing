package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Organizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EventResponseTest {
    @Test
    void maxCapacityTracksThePinnedLayoutIndependentlyOfTheBookingLimit() {
        HallLayout venue = new HallLayout();
        venue.setId(1L);
        venue.setCapacity(900);
        HallLayout layout = new HallLayout();
        layout.setId(2L);
        layout.setVenue(venue.venue());
        layout.setCapacity(140);
        Event event = new Event();
        event.setOrganizer(new Organizer());
        event.setLayout(layout);

        assertEquals(140, EventResponse.from(event, List.of(), 5).maxCapacity());
        layout.setCapacity(160);
        var json = new ObjectMapper().valueToTree(EventResponse.from(event, List.of(), 5));
        assertEquals(160, json.path("maxCapacity").asInt());
        assertEquals(160, json.path("hall").path("capacity").asInt());
        assertEquals(5, json.path("maxTicketsPerBooking").asInt());
    }
}
