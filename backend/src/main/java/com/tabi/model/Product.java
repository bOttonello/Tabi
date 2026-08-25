package com.tabi.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record Product(
        String id,
        String categoryId,
        String name,
        BigDecimal price,
        List<Ingredient> ingredients
) {
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("categoryId", categoryId);
        map.put("name", name);
        map.put("price", price);

        List<Object> ingredientMaps = new ArrayList<>();
        for (Ingredient ingredient : ingredients) {
            ingredientMaps.add(ingredient.toMap());
        }
        map.put("ingredients", ingredientMaps);
        return map;
    }
}
