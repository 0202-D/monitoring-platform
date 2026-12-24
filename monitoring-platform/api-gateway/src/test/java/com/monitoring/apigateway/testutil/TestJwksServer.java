package com.monitoring.apigateway.testutil;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/** Local, deterministic JWKS endpoint for Resource Server integration tests. */
public final class TestJwksServer {

    private static final int PORT = 18097;
    private static HttpServer server;

    private TestJwksServer() {
    }

    public static synchronized String uri() {
        if (server == null) start();
        return "http://127.0.0.1:" + PORT + "/jwks";
    }

    private static void start() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
            server.createContext("/jwks", exchange -> {
                byte[] body = TestJwtUtil.publicJwkSet().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.setExecutor(Executors.newCachedThreadPool(task -> {
                Thread thread = new Thread(task, "gateway-test-jwks");
                thread.setDaemon(true);
                return thread;
            }));
            server.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0), "gateway-test-jwks-shutdown"));
        } catch (Exception e) {
            throw new IllegalStateException("Could not start test JWKS endpoint", e);
        }
    }
}
