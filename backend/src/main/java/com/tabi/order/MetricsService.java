package com.tabi.order;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class MetricsService {
    private final NamedParameterJdbcTemplate jdbc;

    public MetricsService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> snapshot(Long restaurantId) {
        MapSqlParameterSource params = new MapSqlParameterSource("restaurantId", restaurantId);
        String timezone = jdbc.queryForObject("SELECT timezone FROM restaurants WHERE id = :restaurantId", params, String.class);
        LocalDate date = LocalDate.now(ZoneId.of(timezone));
        params.addValue("serviceDate", date);
        List<Row> rows = jdbc.query("""
                SELECT o.status, o.created_at, o.completed_at, o.delivered_at,
                       (SELECT MIN(i.started_at) FROM order_items i WHERE i.order_id = o.id) AS started_at
                FROM restaurant_orders o
                WHERE o.restaurant_id = :restaurantId AND o.service_date = :serviceDate
                """, params, (rs, n) -> new Row(rs.getString("status"), instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("started_at")), instant(rs.getTimestamp("completed_at")),
                instant(rs.getTimestamp("delivered_at"))));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("serviceDate", date.toString());
        result.put("timezone", timezone);
        result.put("generatedAt", Instant.now().toString());
        result.put("totalOrders", rows.size());
        Map<String, Long> counts = new LinkedHashMap<>();
        for (OrderStatus status : OrderStatus.values()) {
            counts.put(status.name(), rows.stream().filter(row -> row.status().equals(status.name())).count());
        }
        result.put("counts", counts);
        result.put("confirmedOrders", rows.stream().filter(row -> row.delivered() != null).count());
        result.put("legacyClosedOrders", rows.stream()
                .filter(row -> row.status().equals("COMPLETED") && row.delivered() == null).count());

        // Averages use only recorded, nonnegative intervals; unknown historical times stay absent.
        List<Row> valid = rows.stream().filter(row -> !row.status().equals("CANCELLED")).toList();
        result.put("queueTime", average(valid, Row::created, Row::started));
        result.put("preparationTime", average(valid, Row::started, Row::ready));
        result.put("readyTime", average(valid, Row::created, Row::ready));
        result.put("pickupTime", average(valid, Row::ready, Row::delivered));
        result.put("totalTime", average(valid, Row::created, Row::delivered));
        result.put("activeOrders", jdbc.queryForObject("""
                SELECT COUNT(*) FROM restaurant_orders
                WHERE restaurant_id = :restaurantId AND status IN ('OPEN', 'IN_PROGRESS', 'READY')
                """, params, Long.class));
        result.put("awaitingPickup", jdbc.queryForObject("""
                SELECT COUNT(*) FROM restaurant_orders
                WHERE restaurant_id = :restaurantId AND status = 'READY'
                """, params, Long.class));
        return result;
    }

    private Map<String, Object> average(List<Row> rows, java.util.function.Function<Row, Instant> from,
                                        java.util.function.Function<Row, Instant> to) {
        var durations = rows.stream().filter(row -> from.apply(row) != null && to.apply(row) != null)
                .mapToLong(row -> Duration.between(from.apply(row), to.apply(row)).getSeconds())
                .filter(seconds -> seconds >= 0).summaryStatistics();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("samples", durations.getCount());
        result.put("seconds", durations.getCount() == 0 ? null : durations.getAverage());
        return result;
    }

    private Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private record Row(String status, Instant created, Instant started, Instant ready, Instant delivered) {
    }
}
