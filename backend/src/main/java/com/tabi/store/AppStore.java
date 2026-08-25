package com.tabi.store;

import com.tabi.model.Ingredient;
import com.tabi.model.MenuCategory;
import com.tabi.model.Order;
import com.tabi.model.OrderItem;
import com.tabi.model.OrderType;
import com.tabi.model.Product;
import com.tabi.model.UserRole;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AppStore {
    private final Map<String, MenuCategory> categories = new LinkedHashMap<>();
    private final Map<String, Product> products = new LinkedHashMap<>();
    private final Map<String, Order> orders = new LinkedHashMap<>();
    private long nextCategoryId = 1;
    private long nextProductId = 1;
    private long nextIngredientId = 1;
    private long nextOrderId = 1;
    private long nextOrderItemId = 1;
    private LocalDate orderDay = LocalDate.now();
    private int nextDailyOrderNumber = 1;

    public UserRole authenticate(String username, String password) {
        if (!"1234".equals(password) || username == null) {
            return null;
        }

        return switch (username.trim().toLowerCase(Locale.ROOT)) {
            case "gerente" -> UserRole.MANAGER;
            case "mesero" -> UserRole.WAITER;
            case "cocinero" -> UserRole.COOK;
            default -> null;
        };
    }

    public synchronized MenuCategory addCategory(String name) {
        String cleanName = requireText(name, "La categoria necesita nombre");
        MenuCategory category = new MenuCategory("cat-" + nextCategoryId++, cleanName);
        categories.put(category.id(), category);
        return category;
    }

    public synchronized Product addProduct(String categoryId, String name, BigDecimal price, List<IngredientDraft> ingredientDrafts) {
        if (!categories.containsKey(categoryId)) {
            throw new IllegalArgumentException("La categoria no existe");
        }
        String cleanName = requireText(name, "El producto necesita nombre");
        if (price == null || price.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("El precio debe ser mayor o igual a cero");
        }
        if (ingredientDrafts == null || ingredientDrafts.isEmpty()) {
            throw new IllegalArgumentException("Agrega al menos un ingrediente con medida");
        }

        List<Ingredient> ingredients = new ArrayList<>();
        for (IngredientDraft draft : ingredientDrafts) {
            String ingredientName = requireText(draft.name(), "Cada ingrediente necesita nombre");
            String unit = requireText(draft.unit(), "Cada ingrediente necesita unidad de medida");
            if (draft.quantity() <= 0) {
                throw new IllegalArgumentException("La cantidad del ingrediente debe ser mayor a cero");
            }
            ingredients.add(new Ingredient("ing-" + nextIngredientId++, ingredientName, draft.quantity(), unit));
        }

        Product product = new Product("prod-" + nextProductId++, categoryId, cleanName, price, List.copyOf(ingredients));
        products.put(product.id(), product);
        return product;
    }

    public synchronized Order createOrder(OrderType type, String customerName, List<OrderLineDraft> lineDrafts) {
        if (type == null) {
            throw new IllegalArgumentException("Selecciona tipo de pedido");
        }
        if (lineDrafts == null || lineDrafts.isEmpty()) {
            throw new IllegalArgumentException("El pedido necesita al menos un producto");
        }

        LocalDate today = LocalDate.now();
        if (!today.equals(orderDay)) {
            orderDay = today;
            nextDailyOrderNumber = 1;
        }

        int dailyNumber = nextDailyOrderNumber++;
        String cleanCustomerName = customerName == null ? "" : customerName.trim();
        if (type == OrderType.TAKE_AWAY && cleanCustomerName.isBlank()) {
            throw new IllegalArgumentException("El take away necesita nombre de quien retira");
        }
        String label = type == OrderType.INDOOR
                ? "InDoor " + dailyNumber
                : "Take Away " + dailyNumber + " " + cleanCustomerName;

        List<OrderItem> items = new ArrayList<>();
        for (OrderLineDraft draft : lineDrafts) {
            Product product = products.get(draft.productId());
            if (product == null) {
                throw new IllegalArgumentException("Un producto del pedido ya no existe");
            }
            if (draft.quantity() <= 0) {
                throw new IllegalArgumentException("La cantidad pedida debe ser mayor a cero");
            }
            items.add(new OrderItem(
                    "item-" + nextOrderItemId++,
                    product.id(),
                    product.name(),
                    product.price(),
                    draft.quantity(),
                    product.ingredients()
            ));
        }

        Order order = new Order(
                "ord-" + nextOrderId++,
                dailyNumber,
                label,
                type,
                cleanCustomerName,
                Instant.now(),
                items
        );
        orders.put(order.id(), order);
        return order;
    }

    public synchronized Order completeOrder(String orderId) {
        Order order = orders.get(orderId);
        if (order == null) {
            throw new IllegalArgumentException("El pedido no existe");
        }
        order.complete();
        return order;
    }

    public synchronized Map<String, Object> menuSnapshot() {
        List<Object> categoryMaps = new ArrayList<>();
        for (MenuCategory category : categories.values()) {
            Map<String, Object> categoryMap = category.toMap();
            List<Object> productMaps = new ArrayList<>();
            for (Product product : products.values()) {
                if (product.categoryId().equals(category.id())) {
                    productMaps.add(product.toMap());
                }
            }
            categoryMap.put("products", productMaps);
            categoryMaps.add(categoryMap);
        }

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("categories", categoryMaps);
        return snapshot;
    }

    public synchronized Map<String, Object> ordersSnapshot() {
        List<Object> orderMaps = new ArrayList<>();
        for (Order order : orders.values()) {
            orderMaps.add(order.toMap());
        }

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("orders", orderMaps);
        return snapshot;
    }

    private String requireText(String value, String message) {
        if (value == null || value.trim().isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    public record IngredientDraft(String name, double quantity, String unit) {
    }

    public record OrderLineDraft(String productId, int quantity) {
    }
}
