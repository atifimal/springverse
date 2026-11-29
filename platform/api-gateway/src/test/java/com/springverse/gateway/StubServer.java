package com.springverse.gateway;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;

/** A tiny HTTP server standing in for a downstream service in gateway tests. */
final class StubServer {

    private StubServer() {
    }

    /**
     * Answers every request with {@code 200 stub:<path>}. Paths ending in {@code /slow} answer after
     * {@code slowMillis}.
     */
    static HttpServer start(long slowMillis) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                if (path.endsWith("/slow")) {
                    sleep(slowMillis);
                }
                byte[] body = ("stub:" + path).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String uri(HttpServer server) {
        return "http://localhost:" + server.getAddress().getPort();
    }

    /** A URI where nothing listens: connections are refused. */
    static String deadUri() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return "http://localhost:" + socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
