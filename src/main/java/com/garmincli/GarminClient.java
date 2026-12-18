package com.garmincli;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** Sends authenticated requests to the Garmin API using whichever auth mode is configured. */
final class GarminClient {
    record Result(int status, String contentType, byte[] body, Map<String, java.util.List<String>> headers) {
        String text() { return new String(body, StandardCharsets.UTF_8); }
        boolean isText() {
            String ct = contentType == null ? "" : contentType.toLowerCase();
            return ct.isEmpty() || ct.contains("json") || ct.contains("text") || ct.contains("xml");
        }
    }

    private final Config cfg;
    private final HttpClient http;
    private final Auth auth;

    GarminClient(Config cfg, HttpClient http, Auth auth) { this.cfg = cfg; this.http = http; this.auth = auth; }

    Result send(String method, String path, Map<String, String> query, String jsonBody) throws IOException, InterruptedException {
        String base = path.startsWith("http") ? path : cfg.apiBase() + path;
        String url = base;
        if (query != null && !query.isEmpty()) url += (base.contains("?") ? "&" : "?") + Auth.form(query);

        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60));
        if ("personal".equals(cfg.mode())) {
            b.header("Authorization", "Bearer " + auth.personalToken(false));
        } else if ("oauth1".equals(cfg.mode())) {
            String tok = cfg.get("oauth1.token");
            if (tok == null) throw new IllegalStateException("Not logged in. Run: auth login");
            b.header("Authorization", auth.oauth1Header(method, base, query, tok, cfg.get("oauth1.secret"), null));
        } else {
            b.header("Authorization", "Bearer " + auth.oauth2AccessToken());
        }
        b.header("Accept", path.contains("/download-service/") ? "*/*" : "application/json");
        if (jsonBody != null) {
            b.header("Content-Type", "application/json");
            b.method(method.toUpperCase(), HttpRequest.BodyPublishers.ofString(jsonBody));
        } else {
            b.method(method.toUpperCase(), HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<byte[]> r = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        return new Result(r.statusCode(), r.headers().firstValue("content-type").orElse(null), r.body(), r.headers().map());
    }
}
