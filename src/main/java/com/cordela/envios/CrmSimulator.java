package com.cordela.envios;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Standalone HTTP simulator. Each request is counted independently of application.
 * Guide prefixes select deterministic scenarios for the demonstration.
 */
public final class CrmSimulator implements AutoCloseable {
    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final ConcurrentHashMap<String, Counters> stats = new ConcurrentHashMap<>();
    private final long responseDelayMs;

    private static class Counters {
        final AtomicInteger requests = new AtomicInteger();
        final AtomicInteger applied = new AtomicInteger();
        final ConcurrentLinkedQueue<String> appliedBodies = new ConcurrentLinkedQueue<>();
    }

    public CrmSimulator(int port, long responseDelayMs) throws IOException {
        this.responseDelayMs = responseDelayMs;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/changes/", this::change);
        server.createContext("/stats/", this::statistics);
        server.setExecutor(executor);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public int requests(String guide) {
        return stats.computeIfAbsent(guide, key -> new Counters()).requests.get();
    }

    public int applied(String guide) {
        return stats.computeIfAbsent(guide, key -> new Counters()).applied.get();
    }

    public List<String> appliedBodies(String guide) {
        return List.copyOf(stats.computeIfAbsent(guide, key -> new Counters()).appliedBodies);
    }

    private void change(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String guide = exchange.getRequestURI().getPath().substring("/changes/".length());
            Counters counters = stats.computeIfAbsent(guide, key -> new Counters());
            int attempt = counters.requests.incrementAndGet();
            if (guide.startsWith("rechazo-")) {
                reply(exchange, 422, "NOT_APPLIED");
            } else if (guide.startsWith("agotado-") || (guide.startsWith("reintento-") && attempt == 1)) {
                reply(exchange, 503, "NOT_APPLIED");
            } else {
                counters.appliedBodies.add(body);
                counters.applied.incrementAndGet();
                if (guide.startsWith("incierto-")) {
                    try {
                        Thread.sleep(responseDelayMs);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                reply(exchange, 200, "APPLIED");
            }
        }
    }

    private void reply(HttpExchange exchange, int code, String outcome) throws IOException {
        exchange.getResponseHeaders().set("X-CRM-Outcome", outcome);
        exchange.sendResponseHeaders(code, -1);
    }

    private void statistics(HttpExchange exchange) throws IOException {
        try (exchange) {
            String guide = exchange.getRequestURI().getPath().substring("/stats/".length());
            String body = "{\"requests\":" + requests(guide) + ",\"applied\":" + applied(guide) + "}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    public static void main(String[] args) throws IOException {
        CrmSimulator simulator = new CrmSimulator(8081, 5000);
        Runtime.getRuntime().addShutdownHook(new Thread(simulator::close));
        System.out.println("CRM simulado: http://localhost:" + simulator.port());
    }
}
