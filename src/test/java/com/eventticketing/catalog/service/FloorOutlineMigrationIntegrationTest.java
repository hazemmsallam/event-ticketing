package com.eventticketing.catalog.service;

import com.eventticketing.catalog.dto.PointItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import com.eventticketing.support.TestDatabase;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.sql.DriverManager;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FloorOutlineMigrationIntegrationTest {
    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @Test
    void materializesFloorsAndOnlyTheSoleAdmissionSectionOfANonSeatedLayout() throws Exception {
        var config = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        config.target("39").load().migrate();
        try (var db = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var sql = db.createStatement()) {
            sql.execute("INSERT INTO hall (id,created_at,updated_at,name) VALUES (1,NOW(),NOW(),'Main')");
            sql.execute("""
                    INSERT INTO hall_layout (id,created_at,updated_at,hall_id,layout_name,capacity,is_seated,
                                             layout_width,layout_height)
                    VALUES (1,NOW(),NOW(),1,'Sized',50,0,1200,700),
                           (2,NOW(),NOW(),1,'Legacy',50,0,NULL,NULL),
                           (3,NOW(),NOW(),1,'Split',50,0,0,600),
                           (4,NOW(),NOW(),1,'Seated',50,1,900,-1),
                           (5,NOW(),NOW(),1,'Custom floor',50,0,NULL,500),
                           (6,NOW(),NOW(),1,'Custom zone',50,0,800,500),
                           (7,NOW(),NOW(),1,'Stand',50,0,800,500),
                           (8,NOW(),NOW(),1,'Incomplete',50,0,NULL,NULL)""");
            sql.execute("""
                    INSERT INTO layout_surface (id,created_at,updated_at,layout_id,surface_key,name,surface_type,points)
                    SELECT id,NOW(),NOW(),id,'@floor','Floor','FLAT',JSON_ARRAY()
                    FROM hall_layout WHERE id <> 8""");
            sql.execute("""
                    INSERT INTO layout_surface (id,created_at,updated_at,layout_id,surface_key,name,surface_type,points)
                    VALUES (17,NOW(),NOW(),7,'west','West','TIERED',JSON_ARRAY())""");
            sql.execute("""
                    UPDATE layout_surface SET points='[{"x":2,"y":3},{"x":500,"y":3},{"x":250,"y":400}]'
                    WHERE id=5""");
            sql.execute("""
                    INSERT INTO section (id,created_at,updated_at,layout_id,surface_id,name,booking_mode,points)
                    VALUES (21,NOW(),NOW(),1,1,'Sized','GENERAL_ADMISSION','[]'),
                           (22,NOW(),NOW(),2,2,'Legacy','GENERAL_ADMISSION','[]'),
                           (23,NOW(),NOW(),3,3,'Left','GENERAL_ADMISSION','[]'),
                           (24,NOW(),NOW(),3,3,'Right','GENERAL_ADMISSION','[]'),
                           (25,NOW(),NOW(),4,4,'Standing','GENERAL_ADMISSION','[]'),
                           (26,NOW(),NOW(),5,5,'Custom floor','GENERAL_ADMISSION','[]'),
                           (27,NOW(),NOW(),6,6,'Custom zone','GENERAL_ADMISSION',
                                '[{"x":10,"y":5},{"x":80,"y":5},{"x":50,"y":75}]'),
                           (28,NOW(),NOW(),7,17,'West','GENERAL_ADMISSION','[]'),
                           (29,NOW(),NOW(),8,NULL,'Unlinked','GENERAL_ADMISSION','[]')""");

            var floors = outlines(sql, "SELECT id, points FROM layout_surface");
            floors.put(1, rectangle(1200, 700));
            floors.put(2, rectangle(1384, 850));
            floors.put(3, rectangle(1384, 600));
            floors.put(4, rectangle(900, 850));
            floors.put(6, rectangle(800, 500));
            floors.put(7, rectangle(800, 500));
            var sections = outlines(sql, "SELECT id, points FROM section");
            sections.put(21, floors.get(1));
            sections.put(22, floors.get(2));
            sections.put(26, floors.get(5));

            config.target("40").load().migrate();

            assertThat(outlines(sql, "SELECT id, points FROM layout_surface")).isEqualTo(floors);
            assertThat(outlines(sql, "SELECT id, points FROM section")).isEqualTo(sections);
            try (var rows = sql.executeQuery("SELECT id, layout_width, layout_height FROM hall_layout")) {
                while (rows.next()) {
                    int id = rows.getInt(1);
                    if (id == 5 || id == 8) {
                        assertThat(rows.getObject(2)).isNull();
                        assertThat(rows.getObject(3)).isEqualTo(id == 5 ? 500 : null);
                    } else {
                        assertThat(new PointItem(rows.getInt(2), rows.getInt(3))).isEqualTo(floors.get(id).get(2));
                    }
                }
            }
        }
    }

    private static List<PointItem> rectangle(int width, int height) {
        return List.of(new PointItem(0, 0), new PointItem(width, 0),
                new PointItem(width, height), new PointItem(0, height));
    }

    private static Map<Integer, List<PointItem>> outlines(Statement sql, String query) throws Exception {
        var mapper = new ObjectMapper();
        Map<Integer, List<PointItem>> result = new HashMap<>();
        try (var rows = sql.executeQuery(query)) {
            while (rows.next()) result.put(rows.getInt(1), List.of(mapper.readValue(rows.getString(2), PointItem[].class)));
        }
        return result;
    }
}
