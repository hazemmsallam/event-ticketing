package com.eventticketing.catalog.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import com.eventticketing.support.TestDatabase;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SeatedSurfaceOutlineMigrationIntegrationTest {
    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @Test
    void copiesOnlyUnambiguousSeatedOutlinesWithinEachLayout() throws SQLException {
        var config = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        config.target("38").load().migrate();
        try (var db = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var sql = db.createStatement()) {
            sql.execute("INSERT INTO hall (id,created_at,updated_at,name) VALUES (1,NOW(),NOW(),'Theatre')");
            sql.execute("""
                    INSERT INTO hall_layout (id,created_at,updated_at,hall_id,layout_name,capacity,is_seated)
                    VALUES (1,NOW(),NOW(),1,'Original',50,1), (2,NOW(),NOW(),1,'Concert',50,1)""");
            sql.execute("""
                    SET @outline = '[{"x":0,"y":0},{"x":100,"y":0},{"x":50,"y":100}]'""");
            sql.execute("""
                    SET @alternate = '[{"x":10,"y":5},{"x":70,"y":5},{"x":50,"y":45}]'""");
            sql.execute("""
                    INSERT INTO layout_surface (id,created_at,updated_at,layout_id,surface_key,name,surface_type,points)
                    VALUES (10,NOW(),NOW(),1,'@floor','Floor','FLAT',@outline),
                           (11,NOW(),NOW(),1,'A','Main','TIERED',@outline),
                           (12,NOW(),NOW(),1,'B','GA','TIERED',@outline),
                           (13,NOW(),NOW(),1,'C','Custom','FLAT',@outline),
                           (14,NOW(),NOW(),1,'D','Split','TIERED',@outline),
                           (15,NOW(),NOW(),1,'E','Shared','TIERED',@outline),
                           (16,NOW(),NOW(),1,'F','Other','TIERED',@outline),
                           (17,NOW(),NOW(),1,'G','Mixed floor','TIERED',@outline),
                           (18,NOW(),NOW(),1,'H','Incomplete','TIERED','[{"x":1,"y":1}]'),
                           (20,NOW(),NOW(),2,'@floor','Floor','FLAT',JSON_ARRAY()),
                           (21,NOW(),NOW(),2,'A','Main','CURVED_TIERED',@alternate)""");
            sql.execute("""
                    INSERT INTO section (id,created_at,updated_at,layout_id,surface_id,name,booking_mode,points)
                    VALUES (30,NOW(),NOW(),1,10,'Floor','SEATED','[]'),
                           (31,NOW(),NOW(),1,11,'Main','SEATED','[]'),
                           (32,NOW(),NOW(),1,12,'Standing','GENERAL_ADMISSION','[]'),
                           (33,NOW(),NOW(),1,13,'Custom','SEATED',@alternate),
                           (34,NOW(),NOW(),1,14,'Left','SEATED','[]'),
                           (35,NOW(),NOW(),1,14,'Right','SEATED','[]'),
                           (36,NOW(),NOW(),1,15,'Shared','SEATED','[]'),
                           (37,NOW(),NOW(),1,NULL,'Cross-stand','SEATED','[]'),
                           (38,NOW(),NOW(),1,17,'Partial','SEATED','[]'),
                           (39,NOW(),NOW(),1,18,'Incomplete','SEATED','[]'),
                           (41,NOW(),NOW(),2,21,'Main','SEATED','[]')""");
            sql.execute("""
                    INSERT INTO seat (created_at,updated_at,layout_id,section_id,surface_id,row_label,row_index,seat_number,label)
                    VALUES (NOW(),NOW(),1,31,11,'A',1,1,'A1'),
                           (NOW(),NOW(),1,36,15,'A',1,2,'A2'),
                           (NOW(),NOW(),1,37,15,'A',1,3,'A3'),
                           (NOW(),NOW(),1,37,16,'A',1,4,'A4'),
                           (NOW(),NOW(),1,38,17,'A',1,5,'A5'),
                           (NOW(),NOW(),1,38,NULL,'A',1,6,'A6'),
                           (NOW(),NOW(),2,41,21,'A',1,1,'A1')""");

            var expected = outlines(sql, "SELECT id, points FROM section");
            var surfaces = outlines(sql, "SELECT id, points FROM layout_surface");
            expected.put(31, surfaces.get(11));
            expected.put(41, surfaces.get(21));
            config.target("39").load().migrate();

            assertThat(outlines(sql, "SELECT id, points FROM section")).isEqualTo(expected);
            assertThat(outlines(sql, "SELECT id, points FROM layout_surface")).isEqualTo(surfaces);
        }
    }

    private static Map<Integer, String> outlines(Statement sql, String query) throws SQLException {
        Map<Integer, String> result = new HashMap<>();
        try (var rows = sql.executeQuery(query)) {
            while (rows.next()) result.put(rows.getInt(1), rows.getString(2));
        }
        return result;
    }
}
