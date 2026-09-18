package com.tabi;

import com.tabi.auth.TabiPrincipal;
import com.tabi.auth.UserRole;
import com.tabi.common.ConflictException;
import com.tabi.menu.MenuService;
import com.tabi.order.OrderController;
import com.tabi.order.OrderService;
import com.tabi.order.OrderType;
import com.tabi.realtime.RealtimeHub;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ActiveProfiles("test")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:tabi-concurrency;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class KitchenConcurrencyIntegrationTest {
    @Autowired private OrderService orders;
    @Autowired private MenuService menu;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @SuppressWarnings("unchecked")
    void simultaneousKitchenUpdatesSendOneReadyNoticeAndAllowOnlyOneConfirmation() throws Exception {
        Long restaurantId = jdbc.queryForObject("SELECT id FROM restaurants WHERE slug = 'tabi-demo'", Long.class);
        Long waiterId = jdbc.queryForObject("SELECT id FROM app_users WHERE username = 'mesero'", Long.class);
        Long cookId = jdbc.queryForObject("SELECT id FROM app_users WHERE username = 'cocinero'", Long.class);
        menu.addCategory(restaurantId, "Concurrencia");
        Long categoryId = jdbc.queryForObject("SELECT id FROM menu_categories WHERE restaurant_id = ? AND name = 'Concurrencia'", Long.class, restaurantId);
        menu.addProduct(restaurantId, new MenuService.AddProductRequest(categoryId, "Plato", BigDecimal.TEN,
                List.of(new MenuService.IngredientRequest("Arroz", BigDecimal.ONE, "g"))));
        Long productId = jdbc.queryForObject("SELECT id FROM products WHERE category_id = ?", Long.class, categoryId);
        Map<String, Object> snapshot = orders.createOrder(restaurantId, waiterId,
                new OrderService.SaveOrderRequest(OrderType.INDOOR, "", "5", "",
                        List.of(new OrderService.OrderLineRequest(productId, 1, ""),
                                new OrderService.OrderLineRequest(productId, 1, "Sin sal"))));
        Map<String, Object> order = ((List<Map<String, Object>>) snapshot.get("orders")).getFirst();
        Long orderId = ((Number) order.get("id")).longValue();
        List<Map<String, Object>> items = (List<Map<String, Object>>) order.get("items");
        Long firstId = ((Number) items.get(0).get("id")).longValue();
        Long secondId = ((Number) items.get(1).get("id")).longValue();
        orders.startItem(restaurantId, cookId, firstId);
        orders.startItem(restaurantId, cookId, secondId);
        RealtimeHub hub = mock(RealtimeHub.class);
        OrderController controller = new OrderController(orders, hub);
        TabiPrincipal cook = new TabiPrincipal(cookId, restaurantId, "cocinero", "Cocinero", "", UserRole.COOK, true);

        runTogether(() -> controller.completeItem(cook, firstId), () -> controller.completeItem(cook, secondId));
        verify(hub, times(1)).broadcastReadyOrder(restaurantId, orderId, order.get("label"));
        assertThat(jdbc.queryForObject("SELECT status FROM restaurant_orders WHERE id = ?", String.class, orderId)).isEqualTo("READY");

        Callable<Boolean> confirm = () -> {
            try {
                orders.confirmDelivery(restaurantId, waiterId, orderId);
                return true;
            } catch (ConflictException expected) {
                return false;
            }
        };
        assertThat(runTogether(confirm, confirm)).containsExactlyInAnyOrder(true, false);
        assertThat(jdbc.queryForObject("SELECT status FROM restaurant_orders WHERE id = ?", String.class, orderId)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT delivered_by FROM restaurant_orders WHERE id = ?", Long.class, orderId)).isEqualTo(waiterId);
    }

    private <T> List<T> runTogether(Callable<T> first, Callable<T> second) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> { start.await(5, TimeUnit.SECONDS); return first.call(); });
            var b = executor.submit(() -> { start.await(5, TimeUnit.SECONDS); return second.call(); });
            start.countDown();
            return List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
        }
    }
}
