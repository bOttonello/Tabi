package com.tabi.model;

import java.util.LinkedHashMap;
import java.util.Map;

public record MenuCategory(String id, String name) {
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("name", name);
        return map;
    }
}
