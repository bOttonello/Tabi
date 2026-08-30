package com.tabi;

import com.tabi.common.ConflictException;
import com.tabi.menu.MenuService;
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
        assertThat(firstOrder(completed)).containsEntry("status", "COMPLETED");
        assertThat(firstItem(firstOrder(completed))).containsEntry("status", "COMPLETED");
        assertThat(jdbc.queryForObject(
                "SELECT completed_by FROM restaurant_orders WHERE id = ?",
                Long.class,
                orderId
        )).isEqualTo(cookId);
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
