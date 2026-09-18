package com.tabi.order;

import com.tabi.common.ConflictException;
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
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class OrderService {
    private static final int MAX_ORDER_ITEMS = 100;
    private static final int MAX_TABLE_LENGTH = 40;
    private static final int MAX_ORDER_NOTES_LENGTH = 1000;
    private static final int MAX_ITEM_NOTES_LENGTH = 500;

    private final NamedParameterJdbcTemplate jdbc;
    private final boolean postgres;
    private final Object localSequenceLock = new Object();

    public OrderService(NamedParameterJdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.postgres = databaseProductName(dataSource).equalsIgnoreCase("PostgreSQL");
    }

    @Transactional
    public Map<String, Object> createOrder(Long restaurantId, Long userId, SaveOrderRequest request) {
        ValidatedOrder order = validate(request);
        LocalDate serviceDate = currentServiceDate(restaurantId);
        int dailyNumber = nextDailyNumber(restaurantId, serviceDate);
        String label = buildLabel(order.type(), dailyNumber, order.customerName(), order.tableNumber());

        Long orderId = insertOrder(restaurantId, userId, serviceDate, dailyNumber, label, order);
        insertOrderItems(restaurantId, orderId, order.items());
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> updateOrder(
            Long restaurantId,
            Long userId,
            Long orderId,
            SaveOrderRequest request
    ) {
        ValidatedOrder order = validate(request);
        LockedOrder lockedOrder = lockOrder(restaurantId, orderId);
        requireEditable(lockedOrder.status());

        String label = buildLabel(
                order.type(),
                lockedOrder.dailyNumber(),
                order.customerName(),
                order.tableNumber()
        );
        jdbc.update(
                """
                UPDATE restaurant_orders
                SET label = :label,
                    order_type = :orderType,
                    customer_name = :customerName,
                    table_number = :tableNumber,
                    notes = :notes,
                    updated_by = :updatedBy,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :orderId AND restaurant_id = :restaurantId
                """,
                new MapSqlParameterSource()
                        .addValue("label", label)
                        .addValue("orderType", order.type().name())
                        .addValue("customerName", order.customerName())
                        .addValue("tableNumber", order.tableNumber())
                        .addValue("notes", order.notes())
                        .addValue("updatedBy", userId)
                        .addValue("orderId", orderId)
                        .addValue("restaurantId", restaurantId)
        );

        jdbc.update("DELETE FROM order_items WHERE order_id = :orderId", new MapSqlParameterSource("orderId", orderId));
        insertOrderItems(restaurantId, orderId, order.items());
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> cancelOrder(Long restaurantId, Long userId, Long orderId) {
        LockedOrder order = lockOrder(restaurantId, orderId);
        requireEditable(order.status());

        jdbc.update(
                """
                UPDATE order_items
                SET status = 'CANCELLED'
                WHERE order_id = :orderId AND status = 'PENDING'
                """,
                new MapSqlParameterSource("orderId", orderId)
        );
        jdbc.update(
                """
                UPDATE restaurant_orders
                SET status = 'CANCELLED', cancelled_by = :userId, cancelled_at = CURRENT_TIMESTAMP
                WHERE id = :orderId AND restaurant_id = :restaurantId
                """,
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("orderId", orderId)
                        .addValue("restaurantId", restaurantId)
        );
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> startItem(Long restaurantId, Long userId, Long itemId) {
        LockedItem item = lockItem(restaurantId, itemId);
        if (item.orderStatus() != OrderStatus.OPEN && item.orderStatus() != OrderStatus.IN_PROGRESS) {
            throw new ConflictException("El pedido ya no admite cambios en cocina");
        }
        if (item.itemStatus() != OrderItemStatus.PENDING) {
            throw new ConflictException("El plato ya fue iniciado o finalizado");
        }

        jdbc.update(
                """
                UPDATE order_items
                SET status = 'IN_PROGRESS', started_by = :userId, started_at = CURRENT_TIMESTAMP
                WHERE id = :itemId AND status = 'PENDING'
                """,
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("itemId", itemId)
        );
        updateOrderProgress(item.orderId(), userId);
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> completeItem(Long restaurantId, Long userId, Long itemId) {
        LockedItem item = lockItem(restaurantId, itemId);
        if (item.orderStatus() != OrderStatus.OPEN && item.orderStatus() != OrderStatus.IN_PROGRESS) {
            throw new ConflictException("El pedido ya no admite cambios en cocina");
        }
        if (item.itemStatus() != OrderItemStatus.IN_PROGRESS) {
            throw new ConflictException("Primero inicia la preparacion del plato");
        }

        jdbc.update(
                """
                UPDATE order_items
                SET status = 'COMPLETED', completed_by = :userId, completed_at = CURRENT_TIMESTAMP
                WHERE id = :itemId AND status = 'IN_PROGRESS'
                """,
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("itemId", itemId)
        );
        updateOrderProgress(item.orderId(), userId);
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> setPriority(Long restaurantId, Long userId, Long orderId, OrderPriority priority) {
        if (priority == null) {
            throw new IllegalArgumentException("Selecciona una prioridad");
        }
        LockedOrder order = lockOrder(restaurantId, orderId);
        if (order.status() != OrderStatus.OPEN && order.status() != OrderStatus.IN_PROGRESS) {
            throw new ConflictException("Solo se puede priorizar un pedido pendiente o en preparacion");
        }
        jdbc.update("""
                UPDATE restaurant_orders
                SET priority = :priority, priority_updated_by = :userId, priority_updated_at = CURRENT_TIMESTAMP
                WHERE id = :orderId AND restaurant_id = :restaurantId
                """, new MapSqlParameterSource()
                .addValue("priority", priority.name()).addValue("userId", userId)
                .addValue("orderId", orderId).addValue("restaurantId", restaurantId));
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> confirmDelivery(Long restaurantId, Long userId, Long orderId) {
        LockedOrder order = lockOrder(restaurantId, orderId);
        if (order.status() != OrderStatus.READY) {
            throw new ConflictException("Solo se puede confirmar un pedido listo y sin entregar");
        }
        // The order lock prevents two tablets from confirming the same delivery.
        jdbc.update("""
                UPDATE restaurant_orders
                SET status = 'COMPLETED', delivered_by = :userId, delivered_at = CURRENT_TIMESTAMP
                WHERE id = :orderId AND restaurant_id = :restaurantId
                """, new MapSqlParameterSource().addValue("userId", userId)
                .addValue("orderId", orderId).addValue("restaurantId", restaurantId));
        return snapshot(restaurantId);
    }

    public Map<String, Object> snapshot(Long restaurantId) {
        LocalDate serviceDate = currentServiceDate(restaurantId);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("restaurantId", restaurantId)
                .addValue("serviceDate", serviceDate);

        List<OrderRow> orders = jdbc.query(
                """
                SELECT id, daily_number, label, order_type, customer_name, table_number, notes,
                       status, priority, created_at, updated_at, completed_at, cancelled_at, delivered_at
                FROM restaurant_orders
                WHERE restaurant_id = :restaurantId
                  AND (service_date = :serviceDate OR status IN ('OPEN', 'IN_PROGRESS', 'READY'))
                ORDER BY created_at, id
                """,
                parameters,
                (rs, rowNum) -> new OrderRow(
                        rs.getLong("id"),
                        rs.getInt("daily_number"),
                        rs.getString("label"),
                        rs.getString("order_type"),
                        rs.getString("customer_name"),
                        rs.getString("table_number"),
                        rs.getString("notes"),
                        OrderStatus.valueOf(rs.getString("status")),
                        rs.getString("priority"),
                        rs.getTimestamp("created_at").toInstant().toString(),
                        timestamp(rs.getTimestamp("updated_at")),
                        timestamp(rs.getTimestamp("completed_at")),
                        timestamp(rs.getTimestamp("cancelled_at")),
                        timestamp(rs.getTimestamp("delivered_at"))
                )
        );

        List<ItemRow> items = jdbc.query(
                """
                SELECT oi.id, oi.order_id, oi.product_id, oi.product_name, oi.unit_price,
                       oi.quantity, oi.status, oi.notes, oi.started_at, oi.completed_at
                FROM order_items oi
                JOIN restaurant_orders o ON o.id = oi.order_id
                WHERE o.restaurant_id = :restaurantId
                  AND (o.service_date = :serviceDate OR o.status IN ('OPEN', 'IN_PROGRESS', 'READY'))
                ORDER BY o.created_at, oi.display_order, oi.id
                """,
                parameters,
                (rs, rowNum) -> new ItemRow(
                        rs.getLong("id"),
                        rs.getLong("order_id"),
                        rs.getLong("product_id"),
                        rs.getString("product_name"),
                        rs.getBigDecimal("unit_price"),
                        rs.getInt("quantity"),
                        OrderItemStatus.valueOf(rs.getString("status")),
                        rs.getString("notes"),
                        timestamp(rs.getTimestamp("started_at")),
                        timestamp(rs.getTimestamp("completed_at"))
                )
        );

        List<ItemIngredientRow> ingredients = jdbc.query(
                """
                SELECT oii.id, oii.order_item_id, oii.name, oii.quantity, oii.unit
                FROM order_item_ingredients oii
                JOIN order_items oi ON oi.id = oii.order_item_id
                JOIN restaurant_orders o ON o.id = oi.order_id
                WHERE o.restaurant_id = :restaurantId
                  AND (o.service_date = :serviceDate OR o.status IN ('OPEN', 'IN_PROGRESS', 'READY'))
                ORDER BY oii.display_order, oii.id
                """,
                parameters,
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
        return Map.of("orders", orderMaps, "serverTime", Instant.now().toString(), "serviceDate", serviceDate.toString());
    }

    private ValidatedOrder validate(SaveOrderRequest request) {
        if (request == null || request.type() == null) {
            throw new IllegalArgumentException("Selecciona tipo de pedido");
        }
        if (request.items() == null || request.items().isEmpty()) {
            throw new IllegalArgumentException("El pedido necesita al menos un producto");
        }
        if (request.items().size() > MAX_ORDER_ITEMS) {
            throw new IllegalArgumentException("El pedido supera el limite de productos");
        }

        String customerName = cleanOptional(request.customerName(), 160, "El nombre de quien retira es demasiado largo");
        String tableNumber = cleanOptional(request.tableNumber(), MAX_TABLE_LENGTH, "La mesa es demasiado larga");
        String notes = cleanOptional(request.notes(), MAX_ORDER_NOTES_LENGTH, "Las observaciones son demasiado largas");
        if (request.type() == OrderType.TAKE_AWAY) {
            if (customerName.isBlank()) {
                throw new IllegalArgumentException("El take away necesita nombre de quien retira");
            }
            tableNumber = "";
        } else {
            if (tableNumber.isBlank()) {
                throw new IllegalArgumentException("El pedido indoor necesita mesa");
            }
            customerName = "";
        }

        List<ValidatedLine> lines = new ArrayList<>();
        for (OrderLineRequest line : request.items()) {
            if (line == null || line.productId() == null || line.quantity() == null || line.quantity() <= 0) {
                throw new IllegalArgumentException("La cantidad pedida debe ser mayor a cero");
            }
            if (line.quantity() > 99) {
                throw new IllegalArgumentException("La cantidad maxima por plato es 99");
            }
            lines.add(new ValidatedLine(
                    line.productId(),
                    line.quantity(),
                    cleanOptional(line.notes(), MAX_ITEM_NOTES_LENGTH, "La observacion de un plato es demasiado larga")
            ));
        }
        return new ValidatedOrder(request.type(), customerName, tableNumber, notes, lines);
    }

    private void requireEditable(OrderStatus status) {
        if (status != OrderStatus.OPEN) {
            throw new ConflictException("El pedido no se puede editar ni cancelar porque cocina ya lo inicio");
        }
    }

    private LockedOrder lockOrder(Long restaurantId, Long orderId) {
        return jdbc.query(
                        """
                        SELECT daily_number, status
                        FROM restaurant_orders
                        WHERE id = :orderId AND restaurant_id = :restaurantId
                        FOR UPDATE
                        """,
                        new MapSqlParameterSource()
                                .addValue("orderId", orderId)
                                .addValue("restaurantId", restaurantId),
                        (rs, rowNum) -> new LockedOrder(
                                rs.getInt("daily_number"),
                                OrderStatus.valueOf(rs.getString("status"))
                        )
                ).stream()
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("El pedido no existe"));
    }

    private LockedItem lockItem(Long restaurantId, Long itemId) {
        Long orderId = jdbc.query(
                        """
                        SELECT oi.order_id
                        FROM order_items oi
                        JOIN restaurant_orders o ON o.id = oi.order_id
                        WHERE oi.id = :itemId AND o.restaurant_id = :restaurantId
                        """,
                        new MapSqlParameterSource()
                                .addValue("itemId", itemId)
                                .addValue("restaurantId", restaurantId),
                        (rs, rowNum) -> rs.getLong("order_id")
                ).stream()
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("El plato no existe"));

        LockedOrder order = lockOrder(restaurantId, orderId);
        OrderItemStatus itemStatus = jdbc.query(
                "SELECT status FROM order_items WHERE id = :itemId FOR UPDATE",
                new MapSqlParameterSource("itemId", itemId),
                (rs, rowNum) -> OrderItemStatus.valueOf(rs.getString("status"))
        ).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("El plato ya no existe"));
        return new LockedItem(orderId, order.status(), itemStatus);
    }

    private void updateOrderProgress(Long orderId, Long userId) {
        List<OrderItemStatus> statuses = jdbc.query(
                "SELECT status FROM order_items WHERE order_id = :orderId",
                new MapSqlParameterSource("orderId", orderId),
                (rs, rowNum) -> OrderItemStatus.valueOf(rs.getString("status"))
        );
        boolean completed = !statuses.isEmpty() && statuses.stream().allMatch(status -> status == OrderItemStatus.COMPLETED);
        if (completed) {
            jdbc.update(
                    """
                    UPDATE restaurant_orders
                    SET status = 'READY', completed_by = :userId, completed_at = CURRENT_TIMESTAMP
                    WHERE id = :orderId
                    """,
                    new MapSqlParameterSource().addValue("userId", userId).addValue("orderId", orderId)
            );
            return;
        }
        jdbc.update(
                "UPDATE restaurant_orders SET status = 'IN_PROGRESS' WHERE id = :orderId",
                new MapSqlParameterSource("orderId", orderId)
        );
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

        // H2 development runs in one process; PostgreSQL uses the atomic upsert above.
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
            ValidatedOrder order
    ) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(
                """
                INSERT INTO restaurant_orders
                    (restaurant_id, service_date, daily_number, label, order_type, customer_name,
                     table_number, notes, status, created_by)
                VALUES
                    (:restaurantId, :serviceDate, :dailyNumber, :label, :orderType, :customerName,
                     :tableNumber, :notes, 'OPEN', :createdBy)
                """,
                new MapSqlParameterSource()
                        .addValue("restaurantId", restaurantId)
                        .addValue("serviceDate", serviceDate)
                        .addValue("dailyNumber", dailyNumber)
                        .addValue("label", label)
                        .addValue("orderType", order.type().name())
                        .addValue("customerName", order.customerName())
                        .addValue("tableNumber", order.tableNumber())
                        .addValue("notes", order.notes())
                        .addValue("createdBy", userId),
                keyHolder,
                new String[]{"id"}
        );
        return requiredKey(keyHolder, "No se pudo crear el pedido");
    }

    private void insertOrderItems(Long restaurantId, Long orderId, List<ValidatedLine> lines) {
        int itemPosition = 0;
        for (ValidatedLine line : lines) {
            ProductSnapshot product = loadProduct(restaurantId, line.productId());
            Long orderItemId = insertOrderItem(orderId, product, line, itemPosition++);
            copyIngredients(product.id(), orderItemId);
        }
    }

    private ProductSnapshot loadProduct(Long restaurantId, Long productId) {
        ProductSnapshot product = jdbc.query(
                        """
                        SELECT p.id, p.name, p.price, p.available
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
                                rs.getBigDecimal("price"),
                                rs.getBoolean("available")
                        )
                ).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Un producto del pedido ya no existe"));
        if (!product.available()) {
            throw new ConflictException(product.name() + " esta agotado");
        }
        return product;
    }

    private Long insertOrderItem(
            Long orderId,
            ProductSnapshot product,
            ValidatedLine line,
            int displayOrder
    ) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(
                """
                INSERT INTO order_items
                    (order_id, product_id, product_name, unit_price, quantity, display_order, status, notes)
                VALUES
                    (:orderId, :productId, :productName, :unitPrice, :quantity, :displayOrder, 'PENDING', :notes)
                """,
                new MapSqlParameterSource()
                        .addValue("orderId", orderId)
                        .addValue("productId", product.id())
                        .addValue("productName", product.name())
                        .addValue("unitPrice", product.price())
                        .addValue("quantity", line.quantity())
                        .addValue("displayOrder", displayOrder)
                        .addValue("notes", line.notes()),
                keyHolder,
                new String[]{"id"}
        );
        return requiredKey(keyHolder, "No se pudo crear el plato del pedido");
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

    private String buildLabel(OrderType type, int dailyNumber, String customerName, String tableNumber) {
        return type == OrderType.INDOOR
                ? "InDoor " + dailyNumber + " - Mesa " + tableNumber
                : "Take Away " + dailyNumber + " " + customerName;
    }

    private String cleanOptional(String value, int maxLength, String message) {
        String clean = value == null ? "" : value.trim();
        if (clean.length() > maxLength) {
            throw new IllegalArgumentException(message);
        }
        return clean;
    }

    private String timestamp(java.sql.Timestamp value) {
        return value == null ? null : value.toInstant().toString();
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

    public record SaveOrderRequest(
            OrderType type,
            String customerName,
            String tableNumber,
            String notes,
            List<OrderLineRequest> items
    ) {
    }

    public record OrderLineRequest(Long productId, Integer quantity, String notes) {
    }

    private record ValidatedOrder(
            OrderType type,
            String customerName,
            String tableNumber,
            String notes,
            List<ValidatedLine> items
    ) {
    }

    private record ValidatedLine(Long productId, int quantity, String notes) {
    }

    private record ProductSnapshot(Long id, String name, BigDecimal price, boolean available) {
    }

    private record LockedOrder(int dailyNumber, OrderStatus status) {
    }

    private record LockedItem(Long orderId, OrderStatus orderStatus, OrderItemStatus itemStatus) {
    }

    private record OrderRow(
            Long id,
            int dailyNumber,
            String label,
            String type,
            String customerName,
            String tableNumber,
            String notes,
            OrderStatus status,
            String priority,
            String createdAt,
            String updatedAt,
            String completedAt,
            String cancelledAt,
            String deliveredAt
    ) {
        Map<String, Object> toMap(List<Map<String, Object>> items) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("dailyNumber", dailyNumber);
            map.put("label", label);
            map.put("type", type);
            map.put("customerName", customerName);
            map.put("tableNumber", tableNumber);
            map.put("notes", notes);
            map.put("status", status.name());
            map.put("priority", priority);
            map.put("deliveredAt", deliveredAt);
            map.put("editable", status == OrderStatus.OPEN);
            map.put("cancellable", status == OrderStatus.OPEN);
            map.put("createdAt", createdAt);
            map.put("updatedAt", updatedAt);
            map.put("completedAt", completedAt);
            map.put("cancelledAt", cancelledAt);
            map.put("items", items);
            return map;
        }
    }

    private record ItemRow(
            Long id,
            Long orderId,
            Long productId,
            String productName,
            BigDecimal unitPrice,
            int quantity,
            OrderItemStatus status,
            String notes,
            String startedAt,
            String completedAt
    ) {
        Map<String, Object> toMap(List<Map<String, Object>> ingredients) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("productId", productId);
            map.put("productName", productName);
            map.put("unitPrice", unitPrice);
            map.put("quantity", quantity);
            map.put("status", status.name());
            map.put("notes", notes);
            map.put("startedAt", startedAt);
            map.put("completedAt", completedAt);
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
