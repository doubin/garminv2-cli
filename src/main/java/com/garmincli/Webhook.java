package com.garmincli;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

/**
 * Minimal receiver for Garmin push/ping notifications (Health, Activity and backfill data are delivered by
 * Garmin POSTing to a public HTTPS URL you register). Expose this port with a tunnel such as ngrok.
 */
final class Webhook {
    private HttpServer server;

    void start(int port, Path logFile) throws IOException {
        if (server != null) throw new IllegalStateException("Webhook already running");
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String shown = Json.looksLikeJson(body) ? Json.pretty(body) : body;
            String entry = "\n[" + Instant.now() + "] " + ex.getRequestMethod() + " " + ex.getRequestURI() + "\n" + shown + "\n";
            System.out.print(entry);
            try {
                Files.writeString(logFile, entry, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ignored) {}
            ex.sendResponseHeaders(200, -1); // Garmin requires a 200 within 30s
            ex.close();
        });
        server.start();
        System.out.println("Webhook listening on http://localhost:" + port + "/  (logging to " + logFile + ")");
    }

    void stop() {
        if (server != null) { server.stop(0); server = null; System.out.println("Webhook stopped."); }
    }

    boolean running() { return server != null; }
}
