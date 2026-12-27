package com.eventticketing.catalog.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import com.eventticketing.support.TestDatabase;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HallLayoutMigrationIntegrationTest {
    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @Test
    void preservesLayoutIdsMediaDefaultsAndSequenceAcrossTheSplit() throws Exception {
        var config = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        config.target("37").load().migrate();
        try (var db = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var sql = db.createStatement()) {
            sql.execute("""
                    INSERT INTO hall (id,created_at,updated_at,name,capacity,is_seated,layout_parent_id,layout_name)
                    VALUES (1,NOW(),NOW(),'Main',200,1,NULL,'Concert'),
                           (2,NOW(),NOW(),'Other',90,1,NULL,'Concert'),
                           (7,NOW(),NOW(),'Main',75,1,1,'Gala')""");
            sql.execute("""
                    UPDATE hall SET default_layout_id=7, hall_type='AMPHITHEATER',
                        image_urls=JSON_ARRAY('/main.jpg'), video_ref=JSON_OBJECT('type','SERVICE','id',REPEAT('a',32))
                    WHERE id=1""");
            sql.execute("INSERT INTO hall_video_file VALUES (REPEAT('a',32),1,1)");
            sql.execute("INSERT INTO hall_video_chunk VALUES (REPEAT('a',32),0,X'AB')");
            sql.execute("""
                    INSERT INTO layout_surface (id,created_at,updated_at,hall_id,surface_key,name,surface_type,points)
                    VALUES (11,NOW(),NOW(),1,'@floor','Floor','FLAT',JSON_ARRAY()),
                           (12,NOW(),NOW(),2,'@floor','Floor','FLAT',JSON_ARRAY()),
                           (17,NOW(),NOW(),7,'@floor','Floor','FLAT',JSON_ARRAY())""");
            sql.execute("""
                    INSERT INTO section (id,created_at,updated_at,hall_id,surface_id,name,booking_mode,points)
                    VALUES (21,NOW(),NOW(),7,17,'VIP','SEATED',JSON_ARRAY())""");
            sql.execute("INSERT INTO organizer (id,created_at,updated_at,name) VALUES (1,NOW(),NOW(),'Organizer')");
            sql.execute("""
                    INSERT INTO event (id,created_at,updated_at,name,start_at,end_at,status,organizer_id,hall_id)
                    VALUES (31,NOW(),NOW(),'Concert',NOW(),NOW(),'DRAFT',1,7)""");
            sql.execute("ALTER TABLE hall AUTO_INCREMENT=901");
            config.target("38").load().migrate();

            assertThat(value(sql, "SELECT COUNT(*) FROM hall")).isEqualTo(2);
            assertThat(value(sql, "SELECT COUNT(*) FROM hall_layout")).isEqualTo(3);
            assertThat(value(sql, "SELECT last_id FROM layout_sequence WHERE seq_name='hall_layout'")).isEqualTo(900);
            assertThat(value(sql, """
                    SELECT COUNT(*) FROM hall h JOIN hall_layout l ON l.id=h.id AND l.hall_id=h.id
                    JOIN hall_video_file f ON f.hall_id=h.id JOIN hall_video_chunk c ON c.file_id=f.file_id
                    WHERE h.id=1 AND h.default_layout_id=7 AND h.hall_type='AMPHITHEATER'
                      AND h.image_urls->>'$[0]'='/main.jpg' AND h.video_ref->>'$.id'=f.file_id
                      AND c.content=X'AB' AND l.capacity=200""")).isOne();
            assertThat(value(sql, """
                    SELECT COUNT(*) FROM information_schema.key_column_usage
                    WHERE table_schema=DATABASE() AND referenced_table_name='hall_layout'
                      AND column_name='layout_id' AND referenced_column_name='id'
                      AND table_name IN ('seat','event','layout_surface','layout_object','section','venue_table')"""))
                    .isEqualTo(6);
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE hall SET default_layout_id=7 WHERE id=2"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_hall_default_layout");
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE section SET surface_id=11 WHERE id=21"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_section_layout_surface");
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE hall_layout SET layout_name='Concert' WHERE id=7"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("uq_layout_name");
            sql.execute("UPDATE hall SET default_layout_id=NULL WHERE id=1");
            assertThat(value(sql, """
                    SELECT l.id FROM event e JOIN hall_layout l ON l.id=e.layout_id
                    JOIN section s ON s.layout_id=l.id
                    WHERE e.id=31 AND l.hall_id=1 AND l.capacity=75 AND s.id=21""")).isEqualTo(7);
        }
    }

    private static long value(Statement sql, String query) throws SQLException {
        try (var rs = sql.executeQuery(query)) {
            assertThat(rs.next()).isTrue();
            return rs.getLong(1);
        }
    }
}
