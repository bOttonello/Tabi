package com.tabi.realtime;

import com.tabi.auth.UserRole;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

@Component
public class RealtimeHub {
    private final Map<UUID, Client> clients = new ConcurrentHashMap<>();

    public SseEmitter register(Long restaurantId, UserRole role) {
        UUID clientId = UUID.randomUUID();
        SseEmitter emitter = new SseEmitter(0L);
        Client client = new Client(restaurantId, role, emitter);
        clients.put(clientId, client);

        emitter.onCompletion(() -> clients.remove(clientId));
        emitter.onTimeout(() -> clients.remove(clientId));
        emitter.onError(error -> clients.remove(clientId));

        send(clientId, client, "connected", Map.of("at", Instant.now().toString()));
        return emitter;
    }

    public void broadcast(Long restaurantId, String event, Object payload) {
        broadcast(restaurantId, event, payload, role -> true);
    }

    public void broadcastNewOrder(Long restaurantId, Object orders) {
        broadcast(restaurantId, "orders", orders, role -> true);
        broadcast(restaurantId, "notification", Map.of("kind", "new-order"), role -> role == UserRole.COOK);
    }

    public void broadcastOrderUpdate(Long restaurantId, Object orders) {
        broadcast(restaurantId, "orders", orders, role -> true);
        broadcast(restaurantId, "notification", Map.of("kind", "order-updated"), role -> role == UserRole.COOK);
    }

    public void broadcastReadyOrder(Long restaurantId, Object orderId, Object label) {
        broadcast(restaurantId, "notification", Map.of("kind", "order-ready", "orderId", orderId, "label", label),
                role -> role == UserRole.WAITER);
    }

    // Heartbeats release disconnected tablets even when no orders are moving.
    @Scheduled(fixedRate = 20_000)
    public void heartbeat() {
        for (Map.Entry<UUID, Client> entry : clients.entrySet()) {
            send(entry.getKey(), entry.getValue(), "heartbeat", Map.of("at", Instant.now().toString()));
        }
    }

    private void broadcast(Long restaurantId, String event, Object payload, Predicate<UserRole> roles) {
        for (Map.Entry<UUID, Client> entry : clients.entrySet()) {
            Client client = entry.getValue();
            if (client.restaurantId().equals(restaurantId) && roles.test(client.role())) {
                send(entry.getKey(), client, event, payload);
            }
        }
    }

    private void send(UUID clientId, Client client, String event, Object payload) {
        try {
            client.emitter().send(SseEmitter.event().name(event).data(payload));
        } catch (IOException | IllegalStateException exception) {
            clients.remove(clientId);
            client.emitter().complete();
        }
    }

    private record Client(Long restaurantId, UserRole role, SseEmitter emitter) {
    }
}
