package com.integrity.bootstrap;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Loopback development entry point for the operational contract. */
public final class LocalFoundation {
    private LocalFoundation() {}

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("INTEGRITY_LOCAL_PORT", "4180"));
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("INTEGRITY_LOCAL_PORT must be between 0 and 65535");
        }
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
        server.createContext("/", LocalFoundation::handle);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
        server.start();
        System.out.println("Integrity foundation listening on http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String requestId = UUID.randomUUID().toString();
            exchange.getResponseHeaders().set("X-Request-ID", requestId);
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");

            if (!"/internal/health/live".equals(exchange.getRequestURI().getRawPath())) {
                problem(exchange, 404, "Not found", requestId);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "GET");
                problem(exchange, 405, "Method not allowed", requestId);
                return;
            }
            send(exchange, 200, "application/json", "{\"status\":\"UP\"}");
        }
    }

    private static void problem(HttpExchange exchange, int status, String title, String requestId)
            throws IOException {
        send(exchange, status, "application/problem+json",
                "{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":"
                        + status + ",\"requestId\":\"" + requestId + "\"}");
    }

    private static void send(HttpExchange exchange, int status, String contentType, String payload)
            throws IOException {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        if ("HEAD".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
