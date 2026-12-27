package com.eventticketing.catalog.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import com.eventticketing.support.TestDatabase;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.sql.DriverManager;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LayoutCleanupMigrationIntegrationTest {
    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @Test
    void retainsSharedSalesSectionsAndDraftNamesAndScopesSeatSurfacesToTheirOwnLayout() throws Exception {
        var config = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        config.target("35").load().migrate();
        try (var db = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var sql = db.createStatement()) {
            sql.execute("""
                    INSERT INTO hall (id, created_at, updated_at, name, capacity, is_seated, num_rows, num_columns)
                    VALUES (1,NOW(),NOW(),'Original',2,1,1,2), (2,NOW(),NOW(),'Other',0,1,NULL,NULL)""");
            sql.execute("""
                    INSERT INTO layout_surface (id, created_at, updated_at, hall_id, surface_key, name, surface_type, points)
                    VALUES (11,NOW(),NOW(),1,'A','East','TIERED',JSON_ARRAY()),
                           (12,NOW(),NOW(),1,'a','West','TIERED',JSON_ARRAY()),
                           (13,NOW(),NOW(),2,'A','Other','TIERED',JSON_ARRAY())""");
            sql.execute("""
                    INSERT INTO section (id, created_at, updated_at, hall_id, name, booking_mode, points)
                    VALUES (10,NOW(),NOW(),1,'VIP','SEATED',JSON_ARRAY())""");
            sql.execute("""
                    INSERT INTO seat (id, created_at, updated_at, hall_id, section_id, section_name, row_label,
                                      row_index, seat_number, label, stand_key)
                    VALUES (1,NOW(),NOW(),1,10,'VIP','B',1,1,'B1','A'),
                           (2,NOW(),NOW(),1,10,'VIP','B',1,2,'B2','a'),
                           (3,NOW(),NOW(),1,NULL,'Unassigned','B',1,3,'B3',NULL)""");

            config.target("36").load().migrate();
            try (var rows = sql.executeQuery("""
                    SELECT id, section_id, surface_id, draft_section_name FROM seat ORDER BY id""")) {
                for (int i = 1; i <= 2; i++) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("id")).isEqualTo(i);
                    assertThat(rows.getLong("section_id")).isEqualTo(10);
                    assertThat(rows.getLong("surface_id")).isEqualTo(10 + i);
                    assertThat(rows.getString("draft_section_name")).isNull();
                }
                assertThat(rows.next()).isTrue();
                assertThat(rows.getObject("surface_id")).isNull();
                assertThat(rows.getString("draft_section_name")).isEqualTo("Unassigned");
                assertThat(rows.next()).isFalse();
            }
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE seat SET surface_id=13 WHERE id=1"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_seat_layout_surface");
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE seat SET draft_section_name='Old' WHERE id=2"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("chk_seat_draft_section_name");
            try (var obsolete = sql.executeQuery("""
                    SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE() AND (
                        (table_name='hall' AND column_name IN ('stands','num_rows','num_columns')) OR
                        (table_name='seat' AND column_name IN ('stand_key','section_name')) OR
                        (table_name='event' AND column_name='max_capacity'))""")) {
                assertThat(obsolete.next()).isFalse();
            }
        }
    }
}
