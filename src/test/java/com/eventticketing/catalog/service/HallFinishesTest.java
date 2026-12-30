package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.VenueTable;
import com.eventticketing.catalog.dto.HallDesign;
import com.eventticketing.catalog.dto.HallResponse;
import com.eventticketing.catalog.dto.SeatMapObject;
import com.eventticketing.catalog.dto.UpdateHallSeatsRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HallFinishesTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private static final String REQUEST = """
        {"layoutWidth":800,"layoutHeight":600,"seats":[],"layoutObjects":[],"stands":[],"sections":[],
         "stagePoints":[],"architectureTemplate":"CUSTOM_HALL",
         "hallDesign":{"version":2,"revision":2,
            "state":{"shape":"rect","w":15,"l":15,"h":7,"look":"classic",
                     "stage":{"form":"none","w":6,"u":0,"v":0},"items":[]},
            "ring":[{"x":0,"z":0},{"x":15,"z":0},{"x":0,"z":15}],
            "scene":{"look":"classic","height":7,"props":[],
             "outline":[{"x":0,"y":0},{"x":360,"y":0},{"x":0,"y":360}],
             "treadFrames":{"hall-rear":{"dx":10,"dy":15,"inner":180,"pitch":22.8,"turn":0.007}},
             "finishes":{
               "base":{"chair":"velvet","upholstery":"#94203d","frame":"gold","table":"satin",
                       "cloth":"#e8c999","flowers":true,"settings":true,"candles":false},
               "sections":{"A":{"chair":"weave","upholstery":"#16455E","frame":"black","table":"damask",
                                "cloth":"#ffe8da","flowers":false,"settings":true,"candles":true}},
               "lights":[{"x":125.5,"y":34,"z":6.5,"tx":48,"ty":150,"tz":0.76,"power":0,"angle":30,"temp":3600}]}
             }}}
        """;

    @Test void finishesSurviveSaveCopyAndReopenAndOnlyReachThe3dViewer() throws Exception {
        var tree = mapper.readTree(REQUEST);
        var finishes = (ObjectNode) tree.at("/hallDesign/scene/finishes");
        finishes.putObject("seats").set("A1", finishes.path("base").deepCopy());
        finishes.putObject("tables").set("t2", finishes.at("/sections/A").deepCopy());
        ((ObjectNode) finishes.path("tables")).set("removed", finishes.path("base").deepCopy());
        var request = mapper.treeToValue(tree, UpdateHallSeatsRequest.class);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request)).isEmpty();
        }
        var original = request.hallDesign().scene().finishes();
        assertThat(original.sections().get("A").frame()).isEqualTo("black");
        assertThat(original.seats().get("A1").upholstery()).isEqualTo("#94203d");
        assertThat(original.tables().get("t2").table()).isEqualTo("damask");
        assertThat(original.lights().getFirst().tz()).isEqualTo(.76);
        var layout = new HallLayout();
        layout.setArchitectureTemplate("CUSTOM_HALL");
        layout.setHallDesign(request.hallDesign().nextRevision());
        var copy = HallLayoutCloner.copyOf(layout);
        var saved = HallResponse.from(copy).hallDesign();
        assertThat(saved.revision()).isEqualTo(3);
        assertThat(saved.scene().treadFrames()).containsKey("hall-rear");
        assertThat(saved.scene().finishes()).isEqualTo(original);
        assertThat(mapper.readValue(mapper.writeValueAsBytes(saved), HallDesign.class)).isEqualTo(saved);
        var table = new VenueTable();
        table.setId(128L);
        table.setTableKey("t2");
        copy.addTable(table);
        var three = (SeatMapObject.SeatingTiers) SeatMapObject.forHall(copy, true).getLast();
        var mobile = three.viewerData().hallScene().finishes();
        assertThat(mobile.tables()).containsOnlyKeys("table:128").containsEntry("table:128", original.tables().get("t2"));
        assertThat(mobile).usingRecursiveComparison().ignoringFields("tables").isEqualTo(original);
        assertThat(HallResponse.from(copy).hallDesign().scene().finishes().tables()).containsOnlyKeys("t2", "removed");
        assertThat(mapper.writeValueAsString(SeatMapObject.forHall(copy, false))).doesNotContain("finishes");
    }

    @Test void oldLayoutsKeepTheirOriginalSceneAndOptionalGroupsCanBeOmitted() throws Exception {
        var scene = (ObjectNode) mapper.readTree(REQUEST).at("/hallDesign/scene");
        var previous = mapper.treeToValue(scene, HallDesign.Scene.class);
        assertThat(mapper.writeValueAsString(previous.finishes())).doesNotContain("seats", "tables");
        var finishes = (ObjectNode) scene.path("finishes");
        finishes.remove("sections");
        finishes.remove("lights");
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(mapper.treeToValue(scene, HallDesign.Scene.class))).isEmpty();
        }
        scene.remove("finishes");
        var oldScene = mapper.treeToValue(scene, HallDesign.Scene.class);
        assertThat(oldScene.finishes()).isNull();
        assertThat(mapper.writeValueAsString(oldScene)).doesNotContain("finishes");
    }

    @Test void singleOverridesRequireValidKeysAndCompleteMaterialsAndAreBoundedPerKind() throws Exception {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String field : new String[]{"seats", "tables"}) {
                var tree = mapper.readTree(REQUEST);
                var finishes = (ObjectNode) tree.at("/hallDesign/scene/finishes");
                var overrides = finishes.putObject(field);
                overrides.set(" ", finishes.path("base"));
                overrides.set("A".repeat(121), finishes.path("base"));
                overrides.putNull("missing");
                var incomplete = (ObjectNode) finishes.path("base").deepCopy();
                incomplete.remove("chair");
                overrides.set("incomplete", incomplete);
                assertThat(validator.validate(mapper.treeToValue(tree, UpdateHallSeatsRequest.class))).hasSize(4);
                overrides.removeAll();
                for (int i = 1; i <= 500; i++) overrides.set("A" + i, finishes.path("base"));
                assertThat(validator.validate(mapper.treeToValue(tree, UpdateHallSeatsRequest.class))).isEmpty();
                overrides.set("A501", finishes.path("base"));
                assertThat(validator.validate(mapper.treeToValue(tree, UpdateHallSeatsRequest.class)))
                        .extracting(v -> v.getPropertyPath().toString())
                        .containsExactly("hallDesign.scene.finishes." + field);
            }
        }
    }

    @Test void rejectsInvalidPropertiesNestedInSaveRequests() throws Exception {
        var tree = mapper.readTree(REQUEST);
        var finishes = (ObjectNode) tree.at("/hallDesign/scene/finishes");
        ((ObjectNode) finishes.path("base")).remove("candles");
        var sections = (ObjectNode) finishes.path("sections");
        ((ObjectNode) sections.path("A")).put("upholstery", "#fff").put("frame", "unknown");
        var lights = finishes.withArray("lights");
        var light = (ObjectNode) lights.get(0);
        light.put("x", -1).put("z", .01).put("tz", 21).put("temp", 9000).put("angle", 100).put("power", 101);
        light.remove("ty");
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var issues = validator.validate(mapper.treeToValue(tree, UpdateHallSeatsRequest.class));
            assertThat(issues).extracting(v -> v.getPropertyPath().toString())
                    .contains("hallDesign.scene.finishes.base.candles", "hallDesign.scene.finishes.sections[A].frame",
                            "hallDesign.scene.finishes.sections[A].upholstery",
                            "hallDesign.scene.finishes.lights[0].ty").hasSize(10);
            while (lights.size() < 7) lights.add(light.deepCopy());
            assertThat(validator.validate(mapper.treeToValue(tree, UpdateHallSeatsRequest.class)))
                    .extracting(v -> v.getPropertyPath().toString()).contains("hallDesign.scene.finishes.lights");
        }
    }

    @Test void rejectsNonNumericSpotlightsAndNonBooleanDecorationFlags() {
        for (var bad : new String[]{"\"NaN\"", "1e999", "true", "\"50\""}) {
            assertThatThrownBy(() -> mapper.readValue(REQUEST.replace("125.5", bad), UpdateHallSeatsRequest.class))
                    .isInstanceOf(JsonProcessingException.class);
        }
        assertThatThrownBy(() -> mapper.readValue(REQUEST.replace("false", "1"), UpdateHallSeatsRequest.class))
                .isInstanceOf(JsonProcessingException.class);
    }
}
