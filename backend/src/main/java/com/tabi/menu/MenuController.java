package com.tabi.menu;

import com.tabi.auth.TabiPrincipal;
import com.tabi.realtime.RealtimeHub;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
@RequestMapping("/api")
public class MenuController {
    private final MenuService menuService;
    private final RealtimeHub realtimeHub;

    public MenuController(MenuService menuService, RealtimeHub realtimeHub) {
        this.menuService = menuService;
        this.realtimeHub = realtimeHub;
    }

    @GetMapping("/menu")
    public Map<String, Object> menu(@AuthenticationPrincipal TabiPrincipal principal) {
        return menuService.snapshot(principal.restaurantId());
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> addCategory(
            @AuthenticationPrincipal TabiPrincipal principal,
            @RequestBody AddCategoryRequest request
    ) {
        Map<String, Object> menu = menuService.addCategory(principal.restaurantId(), request.name());
        realtimeHub.broadcast(principal.restaurantId(), "menu", menu);
        return menu;
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> addProduct(
            @AuthenticationPrincipal TabiPrincipal principal,
            @RequestBody MenuService.AddProductRequest request
    ) {
        Map<String, Object> menu = menuService.addProduct(principal.restaurantId(), request);
        realtimeHub.broadcast(principal.restaurantId(), "menu", menu);
        return menu;
    }

    @PatchMapping("/products/{productId}/availability")
    public Map<String, Object> setProductAvailability(
            @AuthenticationPrincipal TabiPrincipal principal,
            @PathVariable Long productId,
            @RequestBody AvailabilityRequest request
    ) {
        Map<String, Object> menu = menuService.setProductAvailability(
                principal.restaurantId(),
                productId,
                request.available()
        );
        realtimeHub.broadcast(principal.restaurantId(), "menu", menu);
        return menu;
    }

    public record AddCategoryRequest(String name) {
    }

    public record AvailabilityRequest(boolean available) {
    }
}
