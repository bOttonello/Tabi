package com.tabi.order;

import com.tabi.auth.TabiPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class MetricsController {
    private final MetricsService metricsService;

    public MetricsController(MetricsService metricsService) {
        this.metricsService = metricsService;
    }

    @GetMapping("/api/metrics")
    public Map<String, Object> metrics(@AuthenticationPrincipal TabiPrincipal principal) {
        return metricsService.snapshot(principal.restaurantId());
    }
}
