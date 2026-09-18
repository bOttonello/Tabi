package com.tabi;

import com.tabi.common.ConflictException;
import com.tabi.common.ResourceNotFoundException;
import com.tabi.menu.MenuService;
import com.tabi.order.MetricsService;
import com.tabi.order.OrderPriority;
import com.tabi.order.OrderService;
import com.tabi.order.OrderType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ActiveProfiles("test")
@SpringBootTest
@Transactional
class OrderWorkflowIntegrationTest {
    @Autowired
    private MenuService menuService;

    @Autowired
    private OrderService orderService;

    @Autowired
    private MetricsService metricsService;

    @Autowired
    private JdbcTemplate jdbc;

    private Long restaurantId;
    private Long waiterId;
    private Long cookId;
    private Long productId;

    @BeforeEach
    void setUpMenu() {
        restaurantId = jdbc.queryForObject("SELECT id FROM restaurants WHERE slug = 'tabi-demo'", Long.class);
        waiterId = userId("mesero");
        cookId = userId("cocinero");

        Map<String, Object> categories = menuService.addCategory(restaurantId, "Flujo cocina");
        Long categoryId = firstId(categories, "categories");
        Map<String, Object> menu = menuService.addProduct(
                restaurantId,
                new MenuService.AddProductRequest(
                        categoryId,
                        "Risotto de prueba",
                        new BigDecimal("9800"),
                        List.of(new MenuService.IngredientRequest("Arroz", new BigDecimal("180"), "g"))
                )
        );
        productId = productId(menu, categoryId);
    }

    @Test
    void itemProgressLocksOrderAndCompletesItWhenEveryItemIsReady() {
        Map<String, Object> created = orderService.createOrder(
                restaurantId,
                waiterId,
                indoorRequest("4", "Alergia al mani", 2, "Sin queso")
        );
        Map<String, Object> order = firstOrder(created);
        Long orderId = number(order.get("id"));
        Long itemId = number(firstItem(order).get("id"));

        Map<String, Object> edited = orderService.updateOrder(
                restaurantId,
                waiterId,
                orderId,
                indoorRequest("8", "Cliente celiaco", 3, "Sin manteca")
        );
        assertThat(firstOrder(edited)).containsEntry("tableNumber", "8").containsEntry("status", "OPEN");
        assertThat(firstItem(firstOrder(edited))).containsEntry("quantity", 3).containsEntry("notes", "Sin manteca");

        Long editedItemId = number(firstItem(firstOrder(edited)).get("id"));
        Map<String, Object> started = orderService.startItem(restaurantId, cookId, editedItemId);
        assertThat(firstOrder(started)).containsEntry("status", "IN_PROGRESS").containsEntry("editable", false);
        assertThat(firstItem(firstOrder(started))).containsEntry("status", "IN_PROGRESS");

        assertThatThrownBy(() -> orderService.updateOrder(
                restaurantId,
                waiterId,
                orderId,
                indoorRequest("9", "Cambio tardio", 1, "")
        )).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> orderService.cancelOrder(restaurantId, waiterId, orderId))
                .isInstanceOf(ConflictException.class);

        Map<String, Object> completed = orderService.completeItem(restaurantId, cookId, editedItemId);
        assertThat(firstOrder(completed)).containsEntry("status", "READY").containsEntry("deliveredAt", null);
        assertThat(firstItem(firstOrder(completed))).containsEntry("status", "COMPLETED");
        assertThat(jdbc.queryForObject(
                "SELECT completed_by FROM restaurant_orders WHERE id = ?",
                Long.class,
                orderId
        )).isEqualTo(cookId);

        Map<String, Object> delivered = firstOrder(orderService.confirmDelivery(restaurantId, waiterId, orderId));
        assertThat(delivered).containsEntry("status", "COMPLETED");
        assertThat(delivered.get("deliveredAt")).isNotNull();
        assertThat(delivered.get("completedAt")).isEqualTo(firstOrder(completed).get("completedAt"));
        assertThat(jdbc.queryForObject("SELECT delivered_by FROM restaurant_orders WHERE id = ?", Long.class, orderId))
                .isEqualTo(waiterId);
        assertThatThrownBy(() -> orderService.confirmDelivery(restaurantId, waiterId, orderId))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allItemsMustBeReadyBeforeWaiterCanConfirm() {
        Map<String, Object> order = firstOrder(orderService.createOrder(restaurantId, waiterId,
                new OrderService.SaveOrderRequest(OrderType.TAKE_AWAY, "Ana", "", "",
                        List.of(new OrderService.OrderLineRequest(productId, 1, ""),
                                new OrderService.OrderLineRequest(productId, 2, "Sin sal")))));
        Long orderId = number(order.get("id"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) order.get("items");
        Long first = number(items.get(0).get("id"));
        Long second = number(items.get(1).get("id"));
        assertThatThrownBy(() -> orderService.confirmDelivery(restaurantId, waiterId, orderId))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> orderService.completeItem(restaurantId, cookId, first))
                .isInstanceOf(ConflictException.class);
        orderService.startItem(restaurantId, cookId, first);
        assertThat(firstOrder(orderService.completeItem(restaurantId, cookId, first)))
                .containsEntry("status", "IN_PROGRESS").containsEntry("completedAt", null);
        assertThatThrownBy(() -> orderService.confirmDelivery(restaurantId, waiterId, orderId))
                .isInstanceOf(ConflictException.class);
        orderService.startItem(restaurantId, cookId, second);
        assertThat(firstOrder(orderService.completeItem(restaurantId, cookId, second))).containsEntry("status", "READY");
        assertThatThrownBy(() -> orderService.completeItem(restaurantId, cookId, second))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void priorityIsAuditedAndCannotChangeAfterPreparation() {
        Map<String, Object> order = firstOrder(orderService.createOrder(restaurantId, waiterId, indoorRequest("1", "", 1, "")));
        Long orderId = number(order.get("id"));
        Long itemId = number(firstItem(order).get("id"));
        assertThat(order).containsEntry("priority", "NORMAL");
        assertThat(firstOrder(orderService.setPriority(restaurantId, waiterId, orderId, OrderPriority.URGENT)))
                .containsEntry("priority", "URGENT");
        assertThat(jdbc.queryForObject("SELECT priority_updated_by FROM restaurant_orders WHERE id = ?", Long.class, orderId))
                .isEqualTo(waiterId);
        orderService.startItem(restaurantId, cookId, itemId);
        assertThat(firstOrder(orderService.setPriority(restaurantId, cookId, orderId, OrderPriority.NORMAL)))
                .containsEntry("priority", "NORMAL");
        orderService.completeItem(restaurantId, cookId, itemId);
        assertThatThrownBy(() -> orderService.setPriority(restaurantId, waiterId, orderId, OrderPriority.URGENT))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> orderService.setPriority(restaurantId, waiterId, orderId, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> orderService.confirmDelivery(-1L, waiterId, orderId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> orderService.setPriority(-1L, cookId, orderId, OrderPriority.URGENT))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> orderService.startItem(-1L, cookId, itemId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void readyOrdersFromYesterdayRemainVisibleUntilConfirmed() {
        Map<String, Object> order = firstOrder(orderService.createOrder(restaurantId, waiterId, indoorRequest("1", "", 1, "")));
        Long orderId = number(order.get("id"));
        Long itemId = number(firstItem(order).get("id"));
        orderService.startItem(restaurantId, cookId, itemId);
        orderService.completeItem(restaurantId, cookId, itemId);
        jdbc.update("UPDATE restaurant_orders SET service_date = ? WHERE id = ?",
                LocalDate.now(ZoneId.of("America/Argentina/Buenos_Aires")).minusDays(1), orderId);
        Map<String, Object> visible = firstOrder(orderService.snapshot(restaurantId));
        assertThat(visible).containsEntry("status", "READY");
        assertThat(firstItem(visible)).containsEntry("id", itemId);
        assertThat(firstItem(visible).get("ingredients")).asList().isNotEmpty();
        assertThat(metricsService.snapshot(restaurantId)).containsEntry("totalOrders", 0).containsEntry("awaitingPickup", 1L);
        assertThat(orderService.confirmDelivery(restaurantId, waiterId, orderId).get("orders")).asList().isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void metricsUseRecordedIntervalsAndSeparateHistoricalClosures() {
        Map<String, Object> order = firstOrder(orderService.createOrder(restaurantId, waiterId, indoorRequest("1", "", 1, "")));
        Long orderId = number(order.get("id"));
        Instant start = Instant.parse("2026-01-01T12:00:00Z");
        jdbc.update("UPDATE restaurant_orders SET status = 'COMPLETED', created_at = ?, completed_at = ?, delivered_at = ? WHERE id = ?",
                Timestamp.from(start), Timestamp.from(start.plusSeconds(900)), Timestamp.from(start.plusSeconds(1020)), orderId);
        jdbc.update("UPDATE order_items SET started_at = ? WHERE order_id = ?", Timestamp.from(start.plusSeconds(120)), orderId);
        orderService.createOrder(restaurantId, waiterId, indoorRequest("2", "", 1, ""));
        jdbc.update("UPDATE restaurant_orders SET status = 'COMPLETED' WHERE id <> ?", orderId);
        orderService.createOrder(restaurantId, waiterId, indoorRequest("3", "", 1, ""));
        jdbc.update("UPDATE restaurant_orders SET status = 'CANCELLED', completed_at = CURRENT_TIMESTAMP WHERE status = 'OPEN'");

        Map<String, Object> metrics = metricsService.snapshot(restaurantId);
        assertThat(metrics).containsEntry("totalOrders", 3).containsEntry("confirmedOrders", 1L).containsEntry("legacyClosedOrders", 1L);
        assertThat((Map<String, Object>) metrics.get("queueTime")).containsEntry("seconds", 120.0).containsEntry("samples", 1L);
        assertThat((Map<String, Object>) metrics.get("preparationTime")).containsEntry("seconds", 780.0).containsEntry("samples", 1L);
        assertThat((Map<String, Object>) metrics.get("readyTime")).containsEntry("seconds", 900.0).containsEntry("samples", 1L);
        assertThat((Map<String, Object>) metrics.get("pickupTime")).containsEntry("seconds", 120.0).containsEntry("samples", 1L);
        assertThat((Map<String, Object>) metrics.get("totalTime")).containsEntry("seconds", 1020.0).containsEntry("samples", 1L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void emptyMetricsRespectRestaurantTimezoneAndIsolation() {
        orderService.createOrder(restaurantId, waiterId, indoorRequest("1", "", 1, ""));
        jdbc.update("INSERT INTO restaurants (slug, name, timezone) VALUES ('isolated', 'Otro', 'Pacific/Kiritimati')");
        Long other = jdbc.queryForObject("SELECT id FROM restaurants WHERE slug = 'isolated'", Long.class);
        Map<String, Object> metrics = metricsService.snapshot(other);
        assertThat(metrics).containsEntry("totalOrders", 0).containsEntry("activeOrders", 0L)
                .containsEntry("serviceDate", LocalDate.now(ZoneId.of("Pacific/Kiritimati")).toString());
        assertThat((Map<String, Object>) metrics.get("pickupTime")).containsEntry("seconds", null).containsEntry("samples", 0L);
        assertThat(orderService.snapshot(other).get("orders")).asList().isEmpty();
    }

    @Test
    void pendingOrderCanBeCancelledWithItsItems() {
        Map<String, Object> created = orderService.createOrder(
                restaurantId,
                waiterId,
                indoorRequest("3", "", 1, "")
        );
        Long orderId = number(firstOrder(created).get("id"));

        Map<String, Object> cancelled = orderService.cancelOrder(restaurantId, waiterId, orderId);

        assertThat(firstOrder(cancelled)).containsEntry("status", "CANCELLED").containsEntry("cancellable", false);
        assertThat(firstItem(firstOrder(cancelled))).containsEntry("status", "CANCELLED");
    }

    @Test
    void unavailableProductCannotBeAddedToANewOrder() {
        menuService.setProductAvailability(restaurantId, productId, false);

        assertThatThrownBy(() -> orderService.createOrder(
                restaurantId,
                waiterId,
                indoorRequest("2", "", 1, "")
        )).isInstanceOf(ConflictException.class).hasMessageContaining("agotado");
    }

    private OrderService.SaveOrderRequest indoorRequest(
            String tableNumber,
            String notes,
            int quantity,
            String itemNotes
    ) {
        return new OrderService.SaveOrderRequest(
                OrderType.INDOOR,
                "",
                tableNumber,
                notes,
                List.of(new OrderService.OrderLineRequest(productId, quantity, itemNotes))
        );
    }

    private Long userId(String username) {
        return jdbc.queryForObject("SELECT id FROM app_users WHERE username = ?", Long.class, username);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> firstOrder(Map<String, Object> snapshot) {
        return ((List<Map<String, Object>>) snapshot.get("orders")).getFirst();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> firstItem(Map<String, Object> order) {
        return ((List<Map<String, Object>>) order.get("items")).getFirst();
    }

    @SuppressWarnings("unchecked")
    private Long firstId(Map<String, Object> snapshot, String key) {
        return number(((List<Map<String, Object>>) snapshot.get(key)).getFirst().get("id"));
    }

    @SuppressWarnings("unchecked")
    private Long productId(Map<String, Object> menu, Long categoryId) {
        List<Map<String, Object>> categories = (List<Map<String, Object>>) menu.get("categories");
        Map<String, Object> category = categories.stream()
                .filter(item -> categoryId.equals(number(item.get("id"))))
                .findFirst()
                .orElseThrow();
        return number(((List<Map<String, Object>>) category.get("products")).getFirst().get("id"));
    }

    private Long number(Object value) {
        return ((Number) value).longValue();
    }
}
