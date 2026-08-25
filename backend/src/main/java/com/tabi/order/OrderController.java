package com.tabi.order;

import com.tabi.auth.TabiPrincipal;
import com.tabi.realtime.RealtimeHub;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private final OrderService orderService;
    private final RealtimeHub realtimeHub;

    public OrderController(OrderService orderService, RealtimeHub realtimeHub) {
        this.orderService = orderService;
        this.realtimeHub = realtimeHub;
    }

    @GetMapping
    public Map<String, Object> orders(@AuthenticationPrincipal TabiPrincipal principal) {
        return orderService.snapshot(principal.restaurantId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createOrder(
            @AuthenticationPrincipal TabiPrincipal principal,
            @RequestBody OrderService.CreateOrderRequest request
    ) {
        Map<String, Object> orders = orderService.createOrder(principal.restaurantId(), principal.userId(), request);
        realtimeHub.broadcastNewOrder(principal.restaurantId(), orders);
        return orders;
    }

    @PostMapping("/{orderId}/complete")
    public Map<String, Object> completeOrder(
            @AuthenticationPrincipal TabiPrincipal principal,
            @PathVariable Long orderId
    ) {
        Map<String, Object> orders = orderService.completeOrder(principal.restaurantId(), principal.userId(), orderId);
        realtimeHub.broadcast(principal.restaurantId(), "orders", orders);
        return orders;
    }
}
