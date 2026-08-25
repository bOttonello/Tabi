package com.tabi.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Order {
    private final String id;
    private final int dailyNumber;
    private final String label;
    private final OrderType type;
    private final String customerName;
    private final Instant createdAt;
    private final List<OrderItem> items;
    private OrderStatus status;
    private Instant completedAt;

    public Order(
            String id,
            int dailyNumber,
            String label,
            OrderType type,
            String customerName,
            Instant createdAt,
            List<OrderItem> items
    ) {
        this.id = id;
        this.dailyNumber = dailyNumber;
        this.label = label;
        this.type = type;
        this.customerName = customerName;
        this.createdAt = createdAt;
        this.items = List.copyOf(items);
        this.status = OrderStatus.OPEN;
    }

    public String id() {
        return id;
    }

    public OrderStatus status() {
        return status;
    }

    public void complete() {
        status = OrderStatus.COMPLETED;
        completedAt = Instant.now();
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("dailyNumber", dailyNumber);
        map.put("label", label);
        map.put("type", type.name());
        map.put("customerName", customerName);
        map.put("status", status.name());
        map.put("createdAt", createdAt.toString());
        map.put("completedAt", completedAt == null ? null : completedAt.toString());

        List<Object> itemMaps = new ArrayList<>();
        for (OrderItem item : items) {
            itemMaps.add(item.toMap());
        }
        map.put("items", itemMaps);
        return map;
    }
}
