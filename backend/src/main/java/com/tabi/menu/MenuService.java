package com.tabi.menu;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class MenuService {
    private final NamedParameterJdbcTemplate jdbc;

    public MenuService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> snapshot(Long restaurantId) {
        List<CategoryRow> categories = jdbc.query(
                """
                SELECT id, name
                FROM menu_categories
                WHERE restaurant_id = :restaurantId AND active = TRUE
                ORDER BY display_order, id
                """,
                new MapSqlParameterSource("restaurantId", restaurantId),
                categoryMapper()
        );

        List<ProductRow> products = jdbc.query(
                """
                SELECT p.id, p.category_id, p.name, p.price, p.available
                FROM products p
                JOIN menu_categories c ON c.id = p.category_id
                WHERE c.restaurant_id = :restaurantId AND c.active = TRUE AND p.active = TRUE
                ORDER BY p.id
                """,
                new MapSqlParameterSource("restaurantId", restaurantId),
                productMapper()
        );

        List<IngredientRow> ingredients = jdbc.query(
                """
                SELECT i.id, i.product_id, i.name, i.quantity, i.unit
                FROM ingredients i
                JOIN products p ON p.id = i.product_id
                JOIN menu_categories c ON c.id = p.category_id
                WHERE c.restaurant_id = :restaurantId AND c.active = TRUE AND p.active = TRUE
                ORDER BY i.display_order, i.id
                """,
                new MapSqlParameterSource("restaurantId", restaurantId),
                ingredientMapper()
        );

        Map<Long, List<Map<String, Object>>> ingredientsByProduct = new LinkedHashMap<>();
        for (IngredientRow ingredient : ingredients) {
            ingredientsByProduct.computeIfAbsent(ingredient.productId(), ignored -> new ArrayList<>())
                    .add(ingredient.toMap());
        }

        Map<Long, List<Map<String, Object>>> productsByCategory = new LinkedHashMap<>();
        for (ProductRow product : products) {
            productsByCategory.computeIfAbsent(product.categoryId(), ignored -> new ArrayList<>())
                    .add(product.toMap(ingredientsByProduct.getOrDefault(product.id(), List.of())));
        }

        List<Map<String, Object>> categoryMaps = categories.stream()
                .map(category -> category.toMap(productsByCategory.getOrDefault(category.id(), List.of())))
                .toList();
        return Map.of("categories", categoryMaps);
    }

    @Transactional
    public Map<String, Object> addCategory(Long restaurantId, String name) {
        String cleanName = requireText(name, "La categoria necesita nombre");
        Integer displayOrder = jdbc.queryForObject(
                "SELECT COUNT(*) FROM menu_categories WHERE restaurant_id = :restaurantId",
                new MapSqlParameterSource("restaurantId", restaurantId),
                Integer.class
        );

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(
                """
                INSERT INTO menu_categories (restaurant_id, name, display_order)
                VALUES (:restaurantId, :name, :displayOrder)
                """,
                new MapSqlParameterSource()
                        .addValue("restaurantId", restaurantId)
                        .addValue("name", cleanName)
                        .addValue("displayOrder", displayOrder == null ? 0 : displayOrder),
                keyHolder,
                new String[]{"id"}
        );
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> addProduct(Long restaurantId, AddProductRequest request) {
        if (request == null || request.categoryId() == null) {
            throw new IllegalArgumentException("Selecciona una categoria");
        }
        String cleanName = requireText(request.name(), "El producto necesita nombre");
        if (request.price() == null || request.price().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("El precio debe ser mayor o igual a cero");
        }
        if (request.ingredients() == null || request.ingredients().isEmpty()) {
            throw new IllegalArgumentException("Agrega al menos un ingrediente con medida");
        }

        Integer categoryCount = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM menu_categories
                WHERE id = :categoryId AND restaurant_id = :restaurantId AND active = TRUE
                """,
                new MapSqlParameterSource()
                        .addValue("categoryId", request.categoryId())
                        .addValue("restaurantId", restaurantId),
                Integer.class
        );
        if (categoryCount == null || categoryCount == 0) {
            throw new IllegalArgumentException("La categoria no existe");
        }

        KeyHolder productKey = new GeneratedKeyHolder();
        jdbc.update(
                """
                INSERT INTO products (category_id, name, price)
                VALUES (:categoryId, :name, :price)
                """,
                new MapSqlParameterSource()
                        .addValue("categoryId", request.categoryId())
                        .addValue("name", cleanName)
                        .addValue("price", request.price()),
                productKey,
                new String[]{"id"}
        );
        Long productId = requiredKey(productKey, "No se pudo crear el producto");

        int position = 0;
        for (IngredientRequest ingredient : request.ingredients()) {
            String ingredientName = requireText(ingredient.name(), "Cada ingrediente necesita nombre");
            String unit = requireText(ingredient.unit(), "Cada ingrediente necesita unidad de medida");
            if (ingredient.quantity() == null || ingredient.quantity().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("La cantidad del ingrediente debe ser mayor a cero");
            }
            jdbc.update(
                    """
                    INSERT INTO ingredients (product_id, name, quantity, unit, display_order)
                    VALUES (:productId, :name, :quantity, :unit, :displayOrder)
                    """,
                    new MapSqlParameterSource()
                            .addValue("productId", productId)
                            .addValue("name", ingredientName)
                            .addValue("quantity", ingredient.quantity())
                            .addValue("unit", unit)
                            .addValue("displayOrder", position++)
            );
        }
        return snapshot(restaurantId);
    }

    @Transactional
    public Map<String, Object> setProductAvailability(Long restaurantId, Long productId, boolean available) {
        int updated = jdbc.update(
                """
                UPDATE products
                SET available = :available
                WHERE id = :productId AND active = TRUE
                  AND category_id IN (
                      SELECT id FROM menu_categories
                      WHERE restaurant_id = :restaurantId AND active = TRUE
                  )
                """,
                new MapSqlParameterSource()
                        .addValue("available", available)
                        .addValue("productId", productId)
                        .addValue("restaurantId", restaurantId)
        );
        if (updated == 0) {
            throw new IllegalArgumentException("El producto no existe");
        }
        return snapshot(restaurantId);
    }

    private String requireText(String value, String message) {
        if (value == null || value.trim().isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private Long requiredKey(KeyHolder keyHolder, String message) {
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException(message);
        }
        return key.longValue();
    }

    private RowMapper<CategoryRow> categoryMapper() {
        return (rs, rowNum) -> new CategoryRow(rs.getLong("id"), rs.getString("name"));
    }

    private RowMapper<ProductRow> productMapper() {
        return (rs, rowNum) -> new ProductRow(
                rs.getLong("id"),
                rs.getLong("category_id"),
                rs.getString("name"),
                rs.getBigDecimal("price"),
                rs.getBoolean("available")
        );
    }

    private RowMapper<IngredientRow> ingredientMapper() {
        return (rs, rowNum) -> new IngredientRow(
                rs.getLong("id"),
                rs.getLong("product_id"),
                rs.getString("name"),
                rs.getBigDecimal("quantity"),
                rs.getString("unit")
        );
    }

    public record AddProductRequest(
            Long categoryId,
            String name,
            BigDecimal price,
            List<IngredientRequest> ingredients
    ) {
    }

    public record IngredientRequest(String name, BigDecimal quantity, String unit) {
    }

    private record CategoryRow(Long id, String name) {
        Map<String, Object> toMap(List<Map<String, Object>> products) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("name", name);
            map.put("products", products);
            return map;
        }
    }

    private record ProductRow(Long id, Long categoryId, String name, BigDecimal price, boolean available) {
        Map<String, Object> toMap(List<Map<String, Object>> ingredients) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("categoryId", categoryId);
            map.put("name", name);
            map.put("price", price);
            map.put("available", available);
            map.put("ingredients", ingredients);
            return map;
        }
    }

    private record IngredientRow(Long id, Long productId, String name, BigDecimal quantity, String unit) {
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
