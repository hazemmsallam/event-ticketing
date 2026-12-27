package com.eventticketing.catalog.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HallChairOptionsTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void savingARecipeKeepsOnlyArchitectureAndChairAppearance() throws Exception {
        var old = mapper.readValue("""
            {"version":1,"revision":7,"state":{"shape":"rect","w":25,"l":30,"h":7,"look":"classic",
             "floor":true,"rows":"line","cols":4,"per":6,"kindOf":{"floor-0-0":"num"},
             "info":{"floor-0-0":{"name":"Front","qty":24,"chairShape":"armchair"}}},
             "sections":{"floor-0-0":"Front"},"scene":{"look":"classic","height":7}}
            """, HallDesign.class);
        var room = old.nextRevision();
        assertThat(room.revision()).isEqualTo(8);
        assertThat(room.version()).isEqualTo(2);
        assertThat(room.viewerScene().chairShapes()).isEqualTo(Map.of("Front","armchair"));
        String json = mapper.writeValueAsString(room);
        assertThat(json).doesNotContain("kindOf","precision","qty","sections","surfaces","floor-0-0","cols");
        assertThat(mapper.readValue(json, HallDesign.class)).isEqualTo(room);
        assertThat(room.architecture()).isEqualTo(room);
    }

    @Test void repeatedSurfacesStaySeparateAndEditorLabelsStayOffTheViewer() throws Exception {
        var design = mapper.readValue("""
            {"state":{"kindOf":{"s2-0-0":"num"},"info":{},"lastSurface":2,
              "surfaces":{"s1":{"name":"Admin A","type":"flat","width":6,"cols":1,"rows":4,"riseCm":30},
                          "s2":{"name":"Admin B","type":"flat","width":6,"cols":2,"rows":4,"riseCm":30,"x":8}}},
             "sections":{"s2-0-0":"Front"},"scene":{"look":"classic"}}
            """, HallDesign.class);
        assertThat(mapper.readValue(mapper.writeValueAsString(design), HallDesign.class)).isEqualTo(design);
        assertThat(design.state().surfaces()).containsOnlyKeys("s1","s2");
        assertThat(mapper.writeValueAsString(design.viewerScene())).doesNotContain("Admin A","Admin B");
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(design.state().surfaces().get("s2"))).isEmpty();
            assertThat(validator.validate(new HallDesign.Surface("Narrow","flat",0,0,0,3,4,2,30,0))).isNotEmpty();
            assertThat(validator.validate(new HallDesign.Surface("High","tiered",0,0,0,6,30,1,60,100))).isNotEmpty();
        }
    }

    @Test void oldChairProfileIsNowOrdinaryNumberedSeating() throws Exception {
        var design = mapper.readValue("""
            {"state":{"kindOf":{"floor-0-0":"vip","floor-0-1":"num"},
              "info":{"floor-0-0":{"name":"Front","qty":24}}},
             "sections":{"floor-0-0":"Front"},"scene":{"look":"classic"}}
            """, HallDesign.class);
        assertThat(design.state().kindOf()).isEqualTo(Map.of("floor-0-0","num","floor-0-1","num"));
        assertThat(design.state().info().get("floor-0-0")).isEqualTo(
                new HallDesign.Options("Front",24,null,null,"#d4537e","round",52,74));
        assertThat(design.viewerScene().chairShapes()).isEqualTo(Map.of("Front","round"));
        assertThat(mapper.readValue(mapper.writeValueAsString(design), HallDesign.class)).isEqualTo(design);
    }

    @Test void validatesCustomStyleAndSpacing() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(new HallDesign.Options("Royal",20,null,null,"#774411","armchair",58,80))).isEmpty();
            assertThat(validator.validate(new HallDesign.Options("Royal",20,null,null,"blue","invalid",58,60))).hasSize(3);
        }
    }
}
