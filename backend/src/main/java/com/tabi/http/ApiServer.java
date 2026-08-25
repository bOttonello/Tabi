package com.tabi.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tabi.json.Json;
import com.tabi.model.OrderType;
import com.tabi.model.UserRole;
import com.tabi.realtime.SseHub;
import com.tabi.store.AppStore;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

public final class ApiServer {
    private final Path staticRoot;
    private final AppStore store = new AppStore();
    private final SseHub sseHub = new SseHub();

    public ApiServer(Path staticRoot) {
        this.staticRoot = staticRoot;
    }

    public void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newFixedThreadPool(Math.max(8, Runtime.getRuntime().availableProcessors() * 2)));
        server.start();
    }

    private void handle(HttpExchange exchange) throws IOException {
        addCors(exchange);
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }

        try {
            URI uri = exchange.getRequestURI();
            String path = uri.getPath();
            if ("/api/events".equals(path)) {
                requireMethod(exchange, "GET");
                sseHub.addClient(exchange);
                return;
            }
            if (path.startsWith("/api/")) {
                handleApi(exchange, path);
                return;
            }
            serveStatic(exchange, path);
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, Map.of("error", ex.getMessage()));
        } catch (Exception ex) {
            ex.printStackTrace();
            sendJson(exchange, 500, Map.of("error", "Error interno del servidor"));
        }
    }

    private void handleApi(HttpExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase();
        if (method.equals("POST") && path.equals("/api/login")) {
            login(exchange);
            return;
        }
        if (method.equals("GET") && path.equals("/api/menu")) {
            sendJson(exchange, 200, store.menuSnapshot());
            return;
        }
        if (method.equals("POST") && path.equals("/api/categories")) {
            addCategory(exchange);
            return;
        }
        if (method.equals("POST") && path.equals("/api/products")) {
            addProduct(exchange);
            return;
        }
        if (method.equals("GET") && path.equals("/api/orders")) {
            sendJson(exchange, 200, store.ordersSnapshot());
            return;
        }
        if (method.equals("POST") && path.equals("/api/orders")) {
            createOrder(exchange);
            return;
        }
        if (method.equals("POST") && path.matches("^/api/orders/[^/]+/complete$")) {
            String orderId = path.split("/")[3];
            completeOrder(exchange, orderId);
            return;
        }
        sendJson(exchange, 404, Map.of("error", "Ruta no encontrada"));
    }

    private void login(HttpExchange exchange) throws IOException {
        Map<String, Object> body = readJsonObject(exchange);
        UserRole role = store.authenticate(stringValue(body.get("username")), stringValue(body.get("password")));
        if (role == null) {
            sendJson(exchange, 401, Map.of("error", "Usuario o contrasena incorrectos"));
            return;
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("role", role.name());
        response.put("displayName", role.displayName());
        sendJson(exchange, 200, response);
    }

    private void addCategory(HttpExchange exchange) throws IOException {
        Map<String, Object> body = readJsonObject(exchange);
        store.addCategory(stringValue(body.get("name")));
        Map<String, Object> menu = store.menuSnapshot();
        sseHub.broadcast("menu", menu);
        sendJson(exchange, 201, menu);
    }

    private void addProduct(HttpExchange exchange) throws IOException {
        Map<String, Object> body = readJsonObject(exchange);
        String categoryId = stringValue(body.get("categoryId"));
        String name = stringValue(body.get("name"));
        BigDecimal price = bigDecimalValue(body.get("price"));
        List<AppStore.IngredientDraft> ingredients = new ArrayList<>();

        for (Object item : listValue(body.get("ingredients"))) {
            Map<String, Object> ingredient = Json.asObject(item);
            ingredients.add(new AppStore.IngredientDraft(
                    stringValue(ingredient.get("name")),
                    doubleValue(ingredient.get("quantity")),
                    stringValue(ingredient.get("unit"))
            ));
        }

        store.addProduct(categoryId, name, price, ingredients);
        Map<String, Object> menu = store.menuSnapshot();
        sseHub.broadcast("menu", menu);
        sendJson(exchange, 201, menu);
    }

    private void createOrder(HttpExchange exchange) throws IOException {
        Map<String, Object> body = readJsonObject(exchange);
        OrderType type = OrderType.valueOf(stringValue(body.get("type")));
        String customerName = stringValue(body.get("customerName"));
        List<AppStore.OrderLineDraft> lines = new ArrayList<>();

        for (Object item : listValue(body.get("items"))) {
            Map<String, Object> line = Json.asObject(item);
            lines.add(new AppStore.OrderLineDraft(
                    stringValue(line.get("productId")),
                    intValue(line.get("quantity"))
            ));
        }

        store.createOrder(type, customerName, lines);
        Map<String, Object> orders = store.ordersSnapshot();
        sseHub.broadcast("orders", orders);
        sseHub.broadcast("notification", Map.of("kind", "new-order"));
        sendJson(exchange, 201, orders);
    }

    private void completeOrder(HttpExchange exchange, String orderId) throws IOException {
        store.completeOrder(orderId);
        Map<String, Object> orders = store.ordersSnapshot();
        sseHub.broadcast("orders", orders);
        sendJson(exchange, 200, orders);
    }

    private Map<String, Object> readJsonObject(HttpExchange exchange) throws IOException {
        String text = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        return Json.asObject(Json.parse(text));
    }

    private void sendJson(HttpExchange exchange, int status, Object payload) throws IOException {
        byte[] bytes = Json.stringify(payload).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void serveStatic(HttpExchange exchange, String path) throws IOException {
        String cleanPath = path.equals("/") ? "index.html" : path.substring(1);
        Path resolved = staticRoot.resolve(cleanPath).normalize();
        if (!resolved.startsWith(staticRoot) || !Files.exists(resolved) || Files.isDirectory(resolved)) {
            resolved = staticRoot.resolve("index.html").normalize();
        }

        byte[] bytes = Files.readAllBytes(resolved);
        exchange.getResponseHeaders().set("Content-Type", contentType(resolved));
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void addCors(HttpExchange exchange) {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    private void requireMethod(HttpExchange exchange, String expected) {
        if (!expected.equalsIgnoreCase(exchange.getRequestMethod())) {
            throw new IllegalArgumentException("Metodo no permitido");
        }
    }

    private String contentType(Path file) {
        String name = file.getFileName().toString().toLowerCase();
        if (name.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (name.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (name.endsWith(".js")) {
            return "text/javascript; charset=utf-8";
        }
        if (name.endsWith(".svg")) {
            return "image/svg+xml";
        }
        return "application/octet-stream";
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private BigDecimal bigDecimalValue(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (value instanceof String text && !text.isBlank()) {
            return new BigDecimal(text);
        }
        throw new IllegalArgumentException("Valor numerico invalido");
    }

    private double doubleValue(Object value) {
        return bigDecimalValue(value).doubleValue();
    }

    private int intValue(Object value) {
        return bigDecimalValue(value).intValueExact();
    }

    @SuppressWarnings("unchecked")
    private List<Object> listValue(Object value) {
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException("Se esperaba una lista");
        }
        return (List<Object>) list;
    }
}
