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

class VenueTableMigrationIntegrationTest {
    @RegisterExtension
    static final TestDatabase MYSQL = new TestDatabase();

    @Test
    void tablesKeepTheirGeometryAndSalesIdentityWhileChairsResolveOnlyWithinTheirLayout() throws Exception {
        var config = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        config.target("36").load().migrate();
        try (var db = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var sql = db.createStatement()) {
            seedV36(sql);
            config.target("37").load().migrate();

            assertThat(value(sql, "SELECT COUNT(*) FROM venue_table")).isEqualTo(4);
            assertThat(value(sql, "SELECT COUNT(*) FROM layout_object")).isOne();
            assertThat(value(sql, "SELECT id FROM layout_object WHERE object_type='GATE'")).isEqualTo(5);
            assertThat(value(sql, """
                    SELECT COUNT(*) FROM venue_table WHERE id=6 AND surface_id=11 AND table_key IS NULL
                    AND section_id IS NULL AND selling_mode IS NULL AND ticket_mode IS NULL AND guest_capacity IS NULL
                    AND label='9' AND shape='RECTANGLE' AND layout_x=20 AND layout_y=80 AND layout_z=5
                    AND rotation_degrees=90 AND layout_width=120 AND layout_depth=40 AND object_height=15""")).isOne();
            assertThat(value(sql, "SELECT COUNT(*) FROM seat WHERE table_id IS NULL")).isOne();
            assertThat(value(sql, "SELECT table_id FROM seat WHERE id=1")).isEqualTo(7);
            assertThat(value(sql, "SELECT table_id FROM seat WHERE id=2")).isEqualTo(8);
            assertThat(value(sql, "SELECT table_id FROM seat WHERE id=3")).isEqualTo(9);
            assertThat(value(sql, """
                    SELECT COUNT(*) FROM venue_table t
                    JOIN event_table_override o ON o.table_id=t.id
                    JOIN seat_ticket_stock st ON st.table_id=t.id AND st.event_id=o.event_id
                    JOIN booking_table b ON b.table_id=t.id AND b.event_id=o.event_id
                    WHERE t.id=7 AND t.section_id=21 AND t.guest_capacity=1 AND t.selling_mode='WHOLE_TABLE'
                    AND t.ticket_mode='PER_TABLE' AND o.price=45.00 AND st.ticket_number='PASS-1'
                    AND b.active_table_id=7 AND b.table_label='Original'""")).isOne();
            assertThat(value(sql, """
                    SELECT COUNT(*) FROM information_schema.key_column_usage
                    WHERE table_schema=DATABASE() AND table_name IN ('event_table_override','seat_ticket_stock')
                    AND column_name='table_id' AND referenced_table_name='venue_table'""")).isEqualTo(2);
            assertThat(value(sql, """
                    SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
                    AND ((table_name='seat' AND column_name='table_key') OR
                         (table_name='layout_object' AND column_name IN
                            ('table_key','section_id','guest_capacity','selling_mode','ticket_mode')))""")).isZero();
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE seat SET table_id=9 WHERE id=1"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_seat_venue_table");
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE venue_table SET section_id=22 WHERE id=7"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_venue_table_section");
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE venue_table SET surface_id=12 WHERE id=7"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_venue_table_surface");
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE layout_object SET object_type='TABLE' WHERE id=5"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("chk_layout_decoration");
            sql.executeUpdate("""
                    INSERT INTO venue_table (created_at,updated_at,hall_id,surface_id,label)
                    VALUES (NOW(),NOW(),1,11,'new drawing')""");
            assertThat(value(sql, "SELECT LAST_INSERT_ID()")).isGreaterThanOrEqualTo(1_000_000_000L);
        }
    }

    private static void seedV36(Statement sql) throws SQLException {
        sql.execute("""
                INSERT INTO hall (id,created_at,updated_at,name,capacity,is_seated)
                VALUES (1,NOW(),NOW(),'Main',3,1),(2,NOW(),NOW(),'Other',1,1)""");
        sql.execute("""
                INSERT INTO layout_surface (id,created_at,updated_at,hall_id,surface_key,name,surface_type,points)
                VALUES (11,NOW(),NOW(),1,'@floor','Floor','FLAT',JSON_ARRAY()),
                       (12,NOW(),NOW(),2,'@floor','Floor','FLAT',JSON_ARRAY())""");
        sql.execute("""
                INSERT INTO section (id,created_at,updated_at,hall_id,surface_id,name,booking_mode,points)
                VALUES (21,NOW(),NOW(),1,11,'VIP','SEATED',JSON_ARRAY()),
                       (22,NOW(),NOW(),2,12,'VIP','SEATED',JSON_ARRAY())""");
        sql.execute("""
                INSERT INTO layout_object (id,created_at,updated_at,hall_id,object_type,shape,label,
                    layout_x,layout_y,layout_z,rotation_degrees,layout_width,layout_depth,object_height)
                VALUES (5,NOW(),NOW(),1,'GATE',NULL,'Entrance',1,2,0,0,60,5,30),
                       (6,NOW(),NOW(),1,'TABLE','RECTANGLE','9',20,80,5,90,120,40,15)""");
        sql.execute("""
                INSERT INTO layout_object (id,created_at,updated_at,hall_id,object_type,label,section_id,
                    table_key,guest_capacity,selling_mode,ticket_mode)
                VALUES (7,NOW(),NOW(),1,'TABLE','1',21,'A',1,'WHOLE_TABLE','PER_TABLE'),
                       (8,NOW(),NOW(),1,'TABLE','2',21,'a',1,'INDIVIDUAL_SEATS','PER_SEAT'),
                       (9,NOW(),NOW(),2,'TABLE','1',22,'A',1,'WHOLE_TABLE','PER_SEAT')""");
        sql.execute("""
                INSERT INTO seat (id,created_at,updated_at,hall_id,section_id,row_label,row_index,seat_number,label,table_key)
                VALUES (1,NOW(),NOW(),1,21,'B',1,1,'B1','A'),(2,NOW(),NOW(),1,21,'B',1,2,'B2','a'),
                       (3,NOW(),NOW(),2,22,'B',1,1,'B1','A'),(4,NOW(),NOW(),1,21,'B',1,3,'B3',NULL)""");
        sql.execute("INSERT INTO organizer (id,created_at,updated_at,name) VALUES (1,NOW(),NOW(),'Organizer')");
        sql.execute("""
                INSERT INTO event (id,created_at,updated_at,name,start_at,end_at,status,organizer_id,hall_id)
                VALUES (1,NOW(),NOW(),'Concert',NOW(),NOW(),'PUBLISHED',1,1)""");
        sql.execute("""
                INSERT INTO event_table_override (event_id,table_id,selling_mode,ticket_mode,price)
                VALUES (1,7,'WHOLE_TABLE','PER_TABLE',45.00)""");
        sql.execute("""
                INSERT INTO seat_ticket_stock (created_at,updated_at,event_id,table_id,ticket_number,barcode)
                VALUES (NOW(),NOW(),1,7,'PASS-1','BAR-1')""");
        sql.execute("""
                INSERT INTO booking (id,created_at,updated_at,event_id,customer_ref,status,quantity,total_amount,expires_at)
                VALUES (1,NOW(),NOW(),1,'c1','CONFIRMED',1,45.00,NOW())""");
        sql.execute("""
                INSERT INTO booking_table (created_at,updated_at,booking_id,event_id,table_id,table_label,section_id,
                    section_name,guest_capacity,ticket_mode,price,service_fee,status)
                VALUES (NOW(),NOW(),1,1,7,'Original',21,'VIP',1,'PER_TABLE',45.00,0,'BOOKED')""");
    }

    private static long value(Statement sql, String query) throws SQLException {
        try (var rs = sql.executeQuery(query)) {
            assertThat(rs.next()).isTrue();
            return rs.getLong(1);
        }
    }
}
