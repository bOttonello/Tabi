package com.tabi.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record OrderItem(
        String id,
        String productId,
        String productName,
        BigDecimal unitPrice,
        int quantity,
        List<Ingredient> ingredients
) {
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("productId", productId);
        map.put("productName", productName);
        map.put("unitPrice", unitPrice);
        map.put("quantity", quantity);

        List<Object> ingredientMaps = new ArrayList<>();
        for (Ingredient ingredient : ingredients) {
            ingredientMaps.add(ingredient.toMap());
        }
        map.put("ingredients", ingredientMaps);
        return map;
    }
}
