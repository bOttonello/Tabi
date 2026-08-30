package com.tabi;

import com.tabi.menu.MenuService;
import com.tabi.order.OrderService;
import com.tabi.order.OrderType;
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

@ActiveProfiles("test")
@SpringBootTest
@Transactional
class OrderPersistenceIntegrationTest {
    @Autowired
    private MenuService menuService;

    @Autowired
    private OrderService orderService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void menuAndOrderAreStoredWithRecipeAndCreatorSnapshots() {
        Long restaurantId = jdbc.queryForObject("SELECT id FROM restaurants WHERE slug = 'tabi-demo'", Long.class);
        Long waiterId = jdbc.queryForObject("SELECT id FROM app_users WHERE username = 'mesero'", Long.class);

        Map<String, Object> categorySnapshot = menuService.addCategory(restaurantId, "Pastas persistentes");
        Long categoryId = categoryId(categorySnapshot, "Pastas persistentes");
        Map<String, Object> menu = menuService.addProduct(
                restaurantId,
                new MenuService.AddProductRequest(
                        categoryId,
                        "Carbonara persistente",
                        new BigDecimal("12500"),
                        List.of(
                                new MenuService.IngredientRequest("Pasta", new BigDecimal("180"), "g"),
                                new MenuService.IngredientRequest("Huevo", BigDecimal.ONE, "u")
                        )
                )
        );
        Long productId = productId(menu, categoryId, "Carbonara persistente");

        Map<String, Object> orders = orderService.createOrder(
                restaurantId,
                waiterId,
                new OrderService.SaveOrderRequest(
                        OrderType.INDOOR,
                        "",
                        "12",
                        "Alergia a los frutos secos",
                        List.of(new OrderService.OrderLineRequest(productId, 2, "Sin pimienta"))
                )
        );

        assertThat(orders.toString()).contains(
                "InDoor 1 - Mesa 12",
                "Carbonara persistente",
                "Alergia a los frutos secos",
                "Sin pimienta",
                "Pasta",
                "Huevo",
                "PENDING"
        );
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM restaurant_orders", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_item_ingredients", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT created_by FROM restaurant_orders", Long.class)).isEqualTo(waiterId);
    }

    @SuppressWarnings("unchecked")
    private Long categoryId(Map<String, Object> menu, String name) {
        List<Map<String, Object>> categories = (List<Map<String, Object>>) menu.get("categories");
        return categories.stream()
                .filter(category -> name.equals(category.get("name")))
                .map(category -> ((Number) category.get("id")).longValue())
                .findFirst()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private Long productId(Map<String, Object> menu, Long categoryId, String name) {
        List<Map<String, Object>> categories = (List<Map<String, Object>>) menu.get("categories");
        Map<String, Object> category = categories.stream()
                .filter(item -> categoryId.equals(((Number) item.get("id")).longValue()))
                .findFirst()
                .orElseThrow();
        List<Map<String, Object>> products = (List<Map<String, Object>>) category.get("products");
        return products.stream()
                .filter(product -> name.equals(product.get("name")))
                .map(product -> ((Number) product.get("id")).longValue())
                .findFirst()
                .orElseThrow();
    }
}
