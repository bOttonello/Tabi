package com.tabi.model;

import java.util.LinkedHashMap;
import java.util.Map;

public record Ingredient(String id, String name, double quantity, String unit) {
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("name", name);
        map.put("quantity", quantity);
        map.put("unit", unit);
        return map;
    }
}
