package com.tabi.order;

import com.tabi.auth.TabiPrincipal;
import com.tabi.realtime.RealtimeHub;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
            @RequestBody OrderService.SaveOrderRequest request
    ) {
        Map<String, Object> orders = orderService.createOrder(principal.restaurantId(), principal.userId(), request);
        realtimeHub.broadcastNewOrder(principal.restaurantId(), orders);
        return orders;
    }

    @PatchMapping("/{orderId}")
    public Map<String, Object> updateOrder(
            @AuthenticationPrincipal TabiPrincipal principal,
            @PathVariable Long orderId,
            @RequestBody OrderService.SaveOrderRequest request
    ) {
        Map<String, Object> orders = orderService.updateOrder(
                principal.restaurantId(), principal.userId(), orderId, request
        );
        realtimeHub.broadcastOrderUpdate(principal.restaurantId(), orders);
        return orders;
    }

    @DeleteMapping("/{orderId}")
    public Map<String, Object> cancelOrder(
            @AuthenticationPrincipal TabiPrincipal principal,
            @PathVariable Long orderId
    ) {
        Map<String, Object> orders = orderService.cancelOrder(principal.restaurantId(), principal.userId(), orderId);
        realtimeHub.broadcast(principal.restaurantId(), "orders", orders);
        return orders;
    }

    @PostMapping("/items/{itemId}/start")
    public Map<String, Object> startItem(
            @AuthenticationPrincipal TabiPrincipal principal,
            @PathVariable Long itemId
    ) {
        Map<String, Object> orders = orderService.startItem(principal.restaurantId(), principal.userId(), itemId);
        realtimeHub.broadcast(principal.restaurantId(), "orders", orders);
        return orders;
    }

    @PostMapping("/items/{itemId}/complete")
    public Map<String, Object> completeItem(
            @AuthenticationPrincipal TabiPrincipal principal,
            @PathVariable Long itemId
    ) {
        Map<String, Object> orders = orderService.completeItem(principal.restaurantId(), principal.userId(), itemId);
        realtimeHub.broadcast(principal.restaurantId(), "orders", orders);
        return orders;
    }
}
