package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.PointItem;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.eventticketing.common.exception.BusinessRuleException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StageOutlineTest {
    private final PointItem a = new PointItem(0, 0);
    private final PointItem b = new PointItem(100, 0);
    private final PointItem c = new PointItem(100, 80);
    private final PointItem d = new PointItem(0, 60);

    @Test
    void concaveOutlineRoundTripsWithoutCreatingSections() throws Exception {
        var points = List.of(a, b, c, new PointItem(30, 20), d);
        StageOutline.validate(points, 100, 80);
        HallLayout hall = new HallLayout();
        hall.setStagePoints(points);
        var response = HallResponse.from(hall, List.of(), List.of(), List.of());
        var mapper = new ObjectMapper();
        var json = mapper.valueToTree(response);
        assertEquals(0, json.get("sections").size());
        var request = mapper.readValue("{\"stagePoints\":" + json.get("stagePoints") + "}", UpdateHallSeatsRequest.class);
        assertEquals(points, request.stagePoints());
    }

    @Test
    void distinguishesOlderClientsFromExplicitReset() throws Exception {
        var mapper = new ObjectMapper();
        assertNull(mapper.readValue("{}", UpdateHallSeatsRequest.class).stagePoints());
        assertTrue(mapper.readValue("{\"stagePoints\":[]}", UpdateHallSeatsRequest.class).stagePoints().isEmpty());
        StageOutline.validate(null, 100, 80);
        StageOutline.validate(List.of(), 100, 80);
    }

    @Test
    void rejectsInvalidOutlines() {
        for (var points : List.of(List.of(a, b), List.of(a, b, a), List.of(a, b, new PointItem(10, 0)),
                List.of(a, c, b, d), List.of(a, b, new PointItem(-1, 10)),
                List.of(a, b, new PointItem(5, Double.NaN)), List.of(a, b, new PointItem(10, 81)))) {
            assertThrows(BusinessRuleException.class, () -> StageOutline.validate(points, 100, 80));
        }
    }
}
