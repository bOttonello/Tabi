package com.tabi.realtime;

import com.sun.net.httpserver.HttpExchange;
import com.tabi.json.Json;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class SseHub {
    private final Set<Client> clients = ConcurrentHashMap.newKeySet();

    public void addClient(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, 0);

        Client client = new Client(exchange, exchange.getResponseBody());
        clients.add(client);
        client.send("connected", Map.of("at", Instant.now().toString()));
    }

    public void broadcast(String event, Object data) {
        for (Client client : clients) {
            try {
                client.send(event, data);
            } catch (IOException ex) {
                clients.remove(client);
                client.close();
            }
        }
    }

    private static final class Client {
        private final HttpExchange exchange;
        private final OutputStream out;

        private Client(HttpExchange exchange, OutputStream out) {
            this.exchange = exchange;
            this.out = out;
        }

        private synchronized void send(String event, Object data) throws IOException {
            String payload = "event: " + event + "\n"
                    + "data: " + Json.stringify(data) + "\n\n";
            out.write(payload.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        private void close() {
            try {
                out.close();
            } catch (IOException ignored) {
            }
            exchange.close();
        }
    }
}
