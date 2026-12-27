package com.eventticketing.web.admin;

import com.eventticketing.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AssignmentPreviewControllerTest {
    private static final String URL = "/api/halls/assignment-preview";
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AssignmentPreviewController())
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void previewsPhysicalNeighborsWithoutAnEventOrSavedSeatIds() throws Exception {
        String draft = """
                {
                  "quantity":2, "layoutObjects":[], "unavailableLabels":["A-07"],
                  "seats":[
                    {"label":"A-01","rowLabel":"A","rowIndex":1,"seatNumber":1,"sectionKey":"s1",
                     "layoutX":30,"layoutY":70,"layoutWidth":20,"layoutHeight":20,"rotationDegrees":0},
                    {"label":"A-07","rowLabel":"A","rowIndex":1,"seatNumber":7,"sectionKey":"s1",
                     "layoutX":82,"layoutY":70,"layoutWidth":20,"layoutHeight":20,"rotationDegrees":0},
                    {"label":"A-04","rowLabel":"A","rowIndex":1,"seatNumber":4,"sectionKey":"s1",
                     "layoutX":56,"layoutY":70,"layoutWidth":20,"layoutHeight":20,"rotationDegrees":0}
                  ]
                }
                """;
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(draft))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.places", hasSize(3)))
                .andExpect(jsonPath("$.selected", containsInAnyOrder("A-01", "A-04")))
                .andExpect(jsonPath("$.strategy").value("TOGETHER"));
    }

    @Test
    void excludesWholeTableChairsEvenWhenAnotherRowHasTheSameDisplayName() throws Exception {
        String draft = """
                {"quantity":1,"unavailableLabels":[],
                 "layoutObjects":[{"objectType":"TABLE","shape":"RECTANGLE","label":"A",
                   "layoutX":0,"layoutY":0,"layoutWidth":60,"layoutDepth":30,"layoutZ":0,
                   "rotationDegrees":0,"objectHeight":20,"tableKey":"t1","sectionKey":"s1",
                   "guestCapacity":1,"sellingMode":"WHOLE_TABLE","ticketMode":"PER_TABLE"}],
                 "seats":[
                   {"label":"chair","rowLabel":"A","rowIndex":1,"seatNumber":1,"sectionKey":"s1",
                    "layoutX":10,"layoutY":30,"layoutWidth":20,"layoutHeight":20,"rotationDegrees":0,"tableKey":"t1"},
                   {"label":"loose","rowLabel":"A","rowIndex":1,"seatNumber":2,"sectionKey":"s1",
                    "layoutX":35,"layoutY":30,"layoutWidth":20,"layoutHeight":20,"rotationDegrees":0}]}
                """;
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(draft))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selected", containsInAnyOrder("loose")))
                .andExpect(jsonPath("$.places[0].table").value(true))
                .andExpect(jsonPath("$.places[1].table").value(false));
    }

    @Test
    void refusesInvalidDraftBeforeRunningTheAllocator() throws Exception {
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"quantity":0,"seats":[],"layoutObjects":[],"unavailableLabels":[]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors").isNotEmpty());
    }

    @Test
    void malformedDraftDoesNotExposeDeserializationDetails() throws Exception {
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid assignment preview data."));
    }
}
