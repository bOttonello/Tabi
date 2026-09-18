package com.tabi;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;

class KitchenMigrationTest {
    @Test
    void upgradePreservesHistoricalClosuresWithoutInventingDeliveryTimes() throws Exception {
        String url = "jdbc:h2:mem:tabi-upgrade;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("2").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("""
                    INSERT INTO app_users (restaurant_id, username, display_name, password_hash, role)
                    VALUES (1, 'historico', 'Historico', 'unused', 'COOK')
                    """);
            sql.executeUpdate("""
                    INSERT INTO restaurant_orders
                        (restaurant_id, service_date, daily_number, label, order_type, status, created_by, completed_by, completed_at)
                    VALUES (1, CURRENT_DATE, 1, 'Historico', 'INDOOR', 'COMPLETED', 1, 1, CURRENT_TIMESTAMP)
                    """);
        }
        Flyway.configure().dataSource(url, "sa", "").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement();
             var row = sql.executeQuery("SELECT status, priority, completed_at, completed_by, delivered_at, delivered_by FROM restaurant_orders")) {
            assertThat(row.next()).isTrue();
            assertThat(row.getString("status")).isEqualTo("COMPLETED");
            assertThat(row.getString("priority")).isEqualTo("NORMAL");
            assertThat(row.getTimestamp("completed_at")).isNotNull();
            assertThat(row.getLong("completed_by")).isEqualTo(1L);
            assertThat(row.getTimestamp("delivered_at")).isNull();
            assertThat(row.getObject("delivered_by")).isNull();
        }
    }
}
