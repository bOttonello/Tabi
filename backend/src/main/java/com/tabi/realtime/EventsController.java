package com.tabi.realtime;

import com.tabi.auth.TabiPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
public class EventsController {
    private final RealtimeHub realtimeHub;

    public EventsController(RealtimeHub realtimeHub) {
        this.realtimeHub = realtimeHub;
    }

    @GetMapping("/events")
    public SseEmitter events(@AuthenticationPrincipal TabiPrincipal principal) {
        return realtimeHub.register(principal.restaurantId(), principal.role());
    }
}
