package com.tabi.order;

import com.tabi.common.ResourceNotFoundException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class OrderService {
    private final NamedParameterJdbcTemplate jdbc;
    private final boolean postgres;
    private final Object localSequenceLock = new Object();

    public OrderService(NamedParameterJdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.postgres = databaseProductName(dataSource).equalsIgnoreCase("PostgreSQL");
    }

    @Transactional
    public Map<String, Object> createOrder(Long restaurantId, Long userId, CreateOrderRequest request) {
        if (request == null || request.type() == null) {
            throw new IllegalArgumentException("Selecciona tipo de pedido");
        }
        if (request.items() == null || request.items().isEmpty()) {
            throw new IllegalArgumentException("El pedido necesita al menos un producto");
        }

        String customerName = request.customerName() == null ? "" : request.customerName().trim();
        if (request.type() == OrderType.TAKE_AWAY && customerName.isBlank()) {
            throw new IllegalArgumentException("El take away necesita nombre de quien retira");
        }

        LocalDate serviceDate = currentServiceDate(restaurantId);
        int dailyNumber = nextDailyNumber(restaurantId, serviceDate);
        String label = request.type() == OrderType.INDOOR
                ? "InDoor " + dailyNumber
                : "Take Away " + dailyNumber + " " + customerName;

        Long orderId = insertOrder(restaurantId, userId, serviceDate, dailyNumber, label, request.type(), customerName);
        int itemPosition = 0;
        for (OrderLineRequest line : request.items()) {
            if (line.productId() == null || line.quantity() == null || line.quantity() <= 0) {
                throw new IllegalArgumentException("La cantidad pedida debe ser mayor a cero");
            }
            ProductSnapshot product = loadProduct(restaurantId, line.productId());
            Long orderItemId = insertOrderItem(orderId, product, line.quantity(), itemPosition++);
            copyIngredients(product.id(), orderItemId);
        }
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> completeOrder(Long restaurantId, Long userId, Long orderId) {
        int updated = jdbc.update(
                """
                UPDATE restaurant_orders
                SET status = 'COMPLETED', completed_by = :userId, completed_at = CURRENT_TIMESTAMP
                WHERE id = :orderId AND restaurant_id = :restaurantId AND status = 'OPEN'
                """,
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("orderId", orderId)
                        .addValue("restaurantId", restaurantId)
        );
        if (updated == 0) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM restaurant_orders WHERE id = :orderId AND restaurant_id = :restaurantId",
                    new MapSqlParameterSource()
                            .addValue("orderId", orderId)
                            .addValue("restaurantId", restaurantId),
                    Integer.class
            );
            if (count == null || count == 0) {
                throw new ResourceNotFoundException("El pedido no existe");
            }
        }
        return snapshot(restaurantId);
    }

    public Map<String, Object> snapshot(Long restaurantId) {
        List<OrderRow> orders = jdbc.query(
                """
                SELECT id, daily_number, label, order_type, customer_name, status, created_at, completed_at
                FROM restaurant_orders
                WHERE restaurant_id = :restaurantId
                ORDER BY created_at, id
                """,
                new MapSqlParameterSource("restaurantId", restaurantId),
                (rs, rowNum) -> new OrderRow(
                        rs.getLong("id"),
                        rs.getInt("daily_number"),
                        rs.getString("label"),
                        rs.getString("order_type"),
                        rs.getString("customer_name"),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant().toString(),
                        rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant().toString()
                )
        );

        List<ItemRow> items = jdbc.query(
                """
                SELECT oi.id, oi.order_id, oi.product_id, oi.product_name, oi.unit_price, oi.quantity
                FROM order_items oi
                JOIN restaurant_orders o ON o.id = oi.order_id
                WHERE o.restaurant_id = :restaurantId
                ORDER BY oi.display_order, oi.id
                """,
                new MapSqlParameterSource("restaurantId", restaurantId),
                (rs, rowNum) -> new ItemRow(
                        rs.getLong("id"),
                        rs.getLong("order_id"),
                        rs.getLong("product_id"),
                        rs.getString("product_name"),
                        rs.getBigDecimal("unit_price"),
                        rs.getInt("quantity")
                )
        );

        List<ItemIngredientRow> ingredients = jdbc.query(
                """
                SELECT oii.id, oii.order_item_id, oii.name, oii.quantity, oii.unit
                FROM order_item_ingredients oii
                JOIN order_items oi ON oi.id = oii.order_item_id
                JOIN restaurant_orders o ON o.id = oi.order_id
                WHERE o.restaurant_id = :restaurantId
                ORDER BY oii.display_order, oii.id
                """,
                new MapSqlParameterSource("restaurantId", restaurantId),
                (rs, rowNum) -> new ItemIngredientRow(
                        rs.getLong("id"),
                        rs.getLong("order_item_id"),
                        rs.getString("name"),
                        rs.getBigDecimal("quantity"),
                        rs.getString("unit")
                )
        );

        Map<Long, List<Map<String, Object>>> ingredientsByItem = new LinkedHashMap<>();
        for (ItemIngredientRow ingredient : ingredients) {
            ingredientsByItem.computeIfAbsent(ingredient.orderItemId(), ignored -> new ArrayList<>())
                    .add(ingredient.toMap());
        }

        Map<Long, List<Map<String, Object>>> itemsByOrder = new LinkedHashMap<>();
        for (ItemRow item : items) {
            itemsByOrder.computeIfAbsent(item.orderId(), ignored -> new ArrayList<>())
                    .add(item.toMap(ingredientsByItem.getOrDefault(item.id(), List.of())));
        }

        List<Map<String, Object>> orderMaps = orders.stream()
                .map(order -> order.toMap(itemsByOrder.getOrDefault(order.id(), List.of())))
                .toList();
        return Map.of("orders", orderMaps);
    }

    private LocalDate currentServiceDate(Long restaurantId) {
        String timezone = jdbc.queryForObject(
                "SELECT timezone FROM restaurants WHERE id = :restaurantId",
                new MapSqlParameterSource("restaurantId", restaurantId),
                String.class
        );
        return LocalDate.now(ZoneId.of(timezone));
    }

    private int nextDailyNumber(Long restaurantId, LocalDate serviceDate) {
        if (postgres) {
            return jdbc.queryForObject(
                    """
                    INSERT INTO daily_order_sequences (restaurant_id, service_date, next_number)
                    VALUES (:restaurantId, :serviceDate, 2)
                    ON CONFLICT (restaurant_id, service_date)
                    DO UPDATE SET next_number = daily_order_sequences.next_number + 1
                    RETURNING next_number - 1
                    """,
                    new MapSqlParameterSource()
                            .addValue("restaurantId", restaurantId)
                            .addValue("serviceDate", serviceDate),
                    Integer.class
            );
        }

        // The development database runs in one process; PostgreSQL uses the atomic upsert above.
        synchronized (localSequenceLock) {
            List<Integer> numbers = jdbc.query(
                    """
                    SELECT next_number FROM daily_order_sequences
                    WHERE restaurant_id = :restaurantId AND service_date = :serviceDate
                    FOR UPDATE
                    """,
                    new MapSqlParameterSource()
                            .addValue("restaurantId", restaurantId)
                            .addValue("serviceDate", serviceDate),
                    (rs, rowNum) -> rs.getInt("next_number")
            );
            if (numbers.isEmpty()) {
                jdbc.update(
                        """
                        INSERT INTO daily_order_sequences (restaurant_id, service_date, next_number)
                        VALUES (:restaurantId, :serviceDate, 2)
                        """,
                        new MapSqlParameterSource()
                                .addValue("restaurantId", restaurantId)
                                .addValue("serviceDate", serviceDate)
                );
                return 1;
            }
            int number = numbers.getFirst();
            jdbc.update(
                    """
                    UPDATE daily_order_sequences SET next_number = :nextNumber
                    WHERE restaurant_id = :restaurantId AND service_date = :serviceDate
                    """,
                    new MapSqlParameterSource()
                            .addValue("nextNumber", number + 1)
                            .addValue("restaurantId", restaurantId)
                            .addValue("serviceDate", serviceDate)
            );
            return number;
        }
    }

    private Long insertOrder(
            Long restaurantId,
            Long userId,
            LocalDate serviceDate,
            int dailyNumber,
            String label,
            OrderType type,
            String customerName
    ) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(
                """
                INSERT INTO restaurant_orders
                    (restaurant_id, service_date, daily_number, label, order_type, customer_name, status, created_by)
                VALUES
                    (:restaurantId, :serviceDate, :dailyNumber, :label, :orderType, :customerName, 'OPEN', :createdBy)
                """,
                new MapSqlParameterSource()
                        .addValue("restaurantId", restaurantId)
                        .addValue("serviceDate", serviceDate)
                        .addValue("dailyNumber", dailyNumber)
                        .addValue("label", label)
                        .addValue("orderType", type.name())
                        .addValue("customerName", customerName)
                        .addValue("createdBy", userId),
                keyHolder,
                new String[]{"id"}
        );
        return requiredKey(keyHolder, "No se pudo crear el pedido");
    }

    private ProductSnapshot loadProduct(Long restaurantId, Long productId) {
        return jdbc.query(
                        """
                        SELECT p.id, p.name, p.price
                        FROM products p
                        JOIN menu_categories c ON c.id = p.category_id
                        WHERE p.id = :productId AND c.restaurant_id = :restaurantId
                          AND p.active = TRUE AND c.active = TRUE
                        """,
                        new MapSqlParameterSource()
                                .addValue("productId", productId)
                                .addValue("restaurantId", restaurantId),
                        (rs, rowNum) -> new ProductSnapshot(
                                rs.getLong("id"),
                                rs.getString("name"),
                                rs.getBigDecimal("price")
                        )
                ).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Un producto del pedido ya no existe"));
    }

    private Long insertOrderItem(Long orderId, ProductSnapshot product, int quantity, int displayOrder) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(
                """
                INSERT INTO order_items
                    (order_id, product_id, product_name, unit_price, quantity, display_order)
                VALUES
                    (:orderId, :productId, :productName, :unitPrice, :quantity, :displayOrder)
                """,
                new MapSqlParameterSource()
                        .addValue("orderId", orderId)
                        .addValue("productId", product.id())
                        .addValue("productName", product.name())
                        .addValue("unitPrice", product.price())
                        .addValue("quantity", quantity)
                        .addValue("displayOrder", displayOrder),
                keyHolder,
                new String[]{"id"}
        );
        return requiredKey(keyHolder, "No se pudo crear el item del pedido");
    }

    private void copyIngredients(Long productId, Long orderItemId) {
        jdbc.update(
                """
                INSERT INTO order_item_ingredients
                    (order_item_id, ingredient_id, name, quantity, unit, display_order)
                SELECT :orderItemId, id, name, quantity, unit, display_order
                FROM ingredients
                WHERE product_id = :productId
                ORDER BY display_order, id
                """,
                new MapSqlParameterSource()
                        .addValue("orderItemId", orderItemId)
                        .addValue("productId", productId)
        );
    }

    private Long requiredKey(KeyHolder keyHolder, String message) {
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException(message);
        }
        return key.longValue();
    }

    private String databaseProductName(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            return connection.getMetaData().getDatabaseProductName();
        } catch (SQLException exception) {
            throw new IllegalStateException("No se pudo identificar la base de datos", exception);
        }
    }

    public record CreateOrderRequest(OrderType type, String customerName, List<OrderLineRequest> items) {
    }

    public record OrderLineRequest(Long productId, Integer quantity) {
    }

    private record ProductSnapshot(Long id, String name, BigDecimal price) {
    }

    private record OrderRow(
            Long id,
            int dailyNumber,
            String label,
            String type,
            String customerName,
            String status,
            String createdAt,
            String completedAt
    ) {
        Map<String, Object> toMap(List<Map<String, Object>> items) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("dailyNumber", dailyNumber);
            map.put("label", label);
            map.put("type", type);
            map.put("customerName", customerName);
            map.put("status", status);
            map.put("createdAt", createdAt);
            map.put("completedAt", completedAt);
            map.put("items", items);
            return map;
        }
    }

    private record ItemRow(Long id, Long orderId, Long productId, String productName, BigDecimal unitPrice, int quantity) {
        Map<String, Object> toMap(List<Map<String, Object>> ingredients) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("productId", productId);
            map.put("productName", productName);
            map.put("unitPrice", unitPrice);
            map.put("quantity", quantity);
            map.put("ingredients", ingredients);
            return map;
        }
    }

    private record ItemIngredientRow(Long id, Long orderItemId, String name, BigDecimal quantity, String unit) {
        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("name", name);
            map.put("quantity", quantity);
            map.put("unit", unit);
            return map;
        }
    }
}
