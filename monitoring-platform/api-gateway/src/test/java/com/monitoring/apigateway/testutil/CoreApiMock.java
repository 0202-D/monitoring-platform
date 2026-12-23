package com.monitoring.apigateway.testutil;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Имитация Core API на встроенном JDK HttpServer. Позволяет проверить, что
 * Gateway действительно пробрасывает запрос downstream (путь, параметры,
 * заголовки, тело, метод) и возвращает ответ клиенту.
 */
public class CoreApiMock {

    public static class MockRequest {
        public String method;
        public String path;
        public String query;
        public Map<String, List<String>> headers =
                new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        public String body;
    }

    private final List<MockRequest> requests = new CopyOnWriteArrayList<>();
    private final List<HttpExchange> hanging = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private int port;
    private volatile boolean hang;

    public CoreApiMock hang(boolean hang) {
        this.hang = hang;
        return this;
    }

    public int start(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", exchange -> {
            if (hang) {
                hanging.add(exchange);
                return; // никогда не отвечаем — для проверки таймаута
            }
            MockRequest req = new MockRequest();
            req.method = exchange.getRequestMethod().toString();
            req.path = exchange.getRequestURI().getPath();
            req.query = exchange.getRequestURI().getQuery();
            exchange.getRequestHeaders().forEach((k, v) -> req.headers.put(k, new java.util.ArrayList<>(v)));
            req.body = readBody(exchange);
            requests.add(req);

            String body = "{\"status\":\"ok\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.getResponseBody().close();
        });
        server.start();
        port = server.getAddress().getPort();
        return port;
    }

    public String url() {
        return "http://127.0.0.1:" + port;
    }

    public List<MockRequest> requests() {
        return requests;
    }

    public void releaseHanging() {
        for (HttpExchange e : hanging) {
            try {
                e.close();
            } catch (Exception ignored) {
            }
        }
        hanging.clear();
    }

    public void stop() {
        releaseHanging();
        if (server != null) {
            server.stop(0);
        }
    }

    private static String readBody(HttpExchange exchange) {
        try (InputStream is = exchange.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
