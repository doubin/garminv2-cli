package com.garmincli;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

/** OAuth 1.0a (signed requests) and OAuth 2.0 authorization-code + PKCE for the Garmin Connect Developer Program. */
final class Auth {
    private static final SecureRandom RNG = new SecureRandom();
    private final Config cfg;
    private final HttpClient http;

    Auth(Config cfg, HttpClient http) { this.cfg = cfg; this.http = http; }

    // ------------------------------------------------------------------ helpers
    static String enc(String s) {
        // RFC 3986 percent-encoding
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
    }

    static String dec(String s) { return URLDecoder.decode(s, StandardCharsets.UTF_8); }

    static String form(Map<String, String> m) {
        StringJoiner j = new StringJoiner("&");
        m.forEach((k, v) -> j.add(enc(k) + "=" + enc(v)));
        return j.toString();
    }

    static Map<String, String> parseForm(String s) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String kv : s.split("&")) {
            if (kv.isEmpty()) continue;
            int i = kv.indexOf('=');
            m.put(dec(i < 0 ? kv : kv.substring(0, i)), i < 0 ? "" : dec(kv.substring(i + 1)));
        }
        return m;
    }

    private static String b64url(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }

    private static String randomString(int bytes) {
        byte[] b = new byte[bytes];
        RNG.nextBytes(b);
        return b64url(b);
    }

    private String need(String key) {
        String v = cfg.get(key);
        if (v == null || v.isBlank()) throw new IllegalStateException("Missing '" + key + "'. Run: config set " + key + " <value>");
        return v;
    }

    // ------------------------------------------------------------------ OAuth 1.0a
    /** Build the Authorization header for a signed request. {@code query} are URL query params (part of the signature). */
    String oauth1Header(String method, String baseUrl, Map<String, String> query, String token, String tokenSecret,
                        Map<String, String> extraOauth) {
        Map<String, String> oauth = new TreeMap<>();
        oauth.put("oauth_consumer_key", need("client.id"));
        oauth.put("oauth_nonce", randomString(16));
        oauth.put("oauth_signature_method", "HMAC-SHA1");
        oauth.put("oauth_timestamp", String.valueOf(System.currentTimeMillis() / 1000));
        oauth.put("oauth_version", "1.0");
        if (token != null && !token.isEmpty()) oauth.put("oauth_token", token);
        if (extraOauth != null) oauth.putAll(extraOauth);

        List<String[]> all = new ArrayList<>();
        oauth.forEach((k, v) -> all.add(new String[]{enc(k), enc(v)}));
        if (query != null) query.forEach((k, v) -> all.add(new String[]{enc(k), enc(v)}));
        all.sort(Comparator.<String[], String>comparing(a -> a[0]).thenComparing(a -> a[1]));
        StringJoiner norm = new StringJoiner("&");
        for (String[] kv : all) norm.add(kv[0] + "=" + kv[1]);

        String base = method.toUpperCase() + "&" + enc(baseUrl) + "&" + enc(norm.toString());
        String key = enc(need("client.secret")) + "&" + enc(tokenSecret == null ? "" : tokenSecret);
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            oauth.put("oauth_signature", Base64.getEncoder().encodeToString(mac.doFinal(base.getBytes(StandardCharsets.UTF_8))));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        StringJoiner h = new StringJoiner(", ", "OAuth ", "");
        oauth.forEach((k, v) -> h.add(enc(k) + "=\"" + enc(v) + "\""));
        return h.toString();
    }

    /** Interactive OAuth 1.0a three-legged flow. */
    void loginOAuth1(Prompt in) throws IOException, InterruptedException {
        String callback = cfg.get("oauth.redirect", "oob");
        Map<String, String> extra = new HashMap<>();
        extra.put("oauth_callback", callback);
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(cfg.oauth1RequestUrl()))
                .header("Authorization", oauth1Header("POST", cfg.oauth1RequestUrl(), null, null, "", extra))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) throw new IOException("request_token failed: " + r.statusCode() + " " + r.body());
        Map<String, String> rt = parseForm(r.body());

        String url = cfg.oauth1AuthUrl() + "?oauth_token=" + enc(rt.get("oauth_token"))
                + ("oob".equals(callback) ? "" : "&oauth_callback=" + enc(callback));
        System.out.println("\n1. Open this URL in your browser and approve access:\n\n   " + url + "\n");
        System.out.println("2. Garmin will redirect to your callback with ?oauth_token=...&oauth_verifier=...");
        String answer = in.ask("Paste the oauth_verifier (or the full redirect URL)");
        String verifier = extractParam(answer, "oauth_verifier");

        Map<String, String> ex2 = new HashMap<>();
        ex2.put("oauth_verifier", verifier);
        HttpResponse<String> a = http.send(HttpRequest.newBuilder(URI.create(cfg.oauth1AccessUrl()))
                .header("Authorization", oauth1Header("POST", cfg.oauth1AccessUrl(), null, rt.get("oauth_token"), rt.get("oauth_token_secret"), ex2))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        if (a.statusCode() / 100 != 2) throw new IOException("access_token failed: " + a.statusCode() + " " + a.body());
        Map<String, String> at = parseForm(a.body());
        cfg.set("auth.mode", "oauth1");
        cfg.set("oauth1.token", at.get("oauth_token"));
        cfg.set("oauth1.secret", at.get("oauth_token_secret"));
        cfg.save();
        System.out.println("Logged in with OAuth 1.0a. Token saved to " + Config.FILE);
    }

    // ------------------------------------------------------------------ OAuth 2.0 + PKCE
    void loginOAuth2(Prompt in) throws IOException, InterruptedException {
        String redirect = need("oauth.redirect");
        String verifier = randomString(48);
        String challenge;
        try {
            challenge = b64url(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) { throw new IllegalStateException(e); }
        String state = randomString(12);

        Map<String, String> q = new LinkedHashMap<>();
        q.put("response_type", "code");
        q.put("client_id", need("client.id"));
        q.put("code_challenge", challenge);
        q.put("code_challenge_method", "S256");
        q.put("redirect_uri", redirect);
        q.put("state", state);
        System.out.println("\n1. Open this URL in your browser and approve access:\n\n   " + cfg.oauth2AuthUrl() + "?" + form(q) + "\n");
        System.out.println("2. After approval you are redirected to " + redirect + "?code=...&state=...");
        String answer = in.ask("Paste the code (or the full redirect URL)");
        String code = extractParam(answer, "code");
        String gotState = answer.contains("state=") ? extractParam(answer, "state") : null;
        if (gotState != null && !gotState.equals(state)) throw new IOException("State mismatch - aborting (possible CSRF).");

        Map<String, String> body = new LinkedHashMap<>();
        body.put("grant_type", "authorization_code");
        body.put("client_id", need("client.id"));
        body.put("client_secret", need("client.secret"));
        body.put("code", code);
        body.put("code_verifier", verifier);
        body.put("redirect_uri", redirect);
        storeOAuth2Tokens(postForm(cfg.oauth2TokenUrl(), body));
        System.out.println("Logged in with OAuth 2.0. Tokens saved to " + Config.FILE);
    }

    /** Returns a valid access token, refreshing if it is about to expire. */
    String oauth2AccessToken() throws IOException, InterruptedException {
        String access = cfg.get("oauth2.access");
        long exp = Long.parseLong(cfg.get("oauth2.expires", "0"));
        if (access != null && System.currentTimeMillis() / 1000 < exp - 60) return access;
        String refresh = cfg.get("oauth2.refresh");
        if (refresh == null) throw new IllegalStateException("Not logged in. Run: auth login");
        Map<String, String> body = new LinkedHashMap<>();
        body.put("grant_type", "refresh_token");
        body.put("client_id", need("client.id"));
        body.put("client_secret", need("client.secret"));
        body.put("refresh_token", refresh);
        storeOAuth2Tokens(postForm(cfg.oauth2TokenUrl(), body));
        return cfg.get("oauth2.access");
    }

    private void storeOAuth2Tokens(String json) throws IOException {
        String access = Json.field(json, "access_token");
        if (access == null) throw new IOException("Token response had no access_token: " + json);
        String expiresIn = Json.field(json, "expires_in");
        cfg.set("auth.mode", "oauth2");
        cfg.set("oauth2.access", access);
        String refresh = Json.field(json, "refresh_token");
        if (refresh != null) cfg.set("oauth2.refresh", refresh);
        long ttl = expiresIn == null ? 3600 : (long) Double.parseDouble(expiresIn);
        cfg.set("oauth2.expires", String.valueOf(System.currentTimeMillis() / 1000 + ttl));
        cfg.save();
    }

    private String postForm(String url, Map<String, String> body) throws IOException, InterruptedException {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(body))).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) throw new IOException("Token endpoint returned " + r.statusCode() + ": " + r.body());
        return r.body();
    }

    // ------------------------------------------------------------------ Personal API key -> 24h bearer token
    static final String PERSONAL_TOKEN_PATH = "/personalapitoken-service/personal-api/personal-api-key/token";

    String personalToken(boolean force) throws IOException, InterruptedException {
        String tok = cfg.get("personal.token");
        long exp = Long.parseLong(cfg.get("personal.expires", "0"));
        if (!force && tok != null && System.currentTimeMillis() / 1000 < exp - 60) return tok;
        String key = cfg.get("personal.key");
        if (key == null || key.isBlank()) throw new IllegalStateException("Missing personal.key. Run 'setup'.");
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(cfg.personalBase() + PERSONAL_TOKEN_PATH))
                .header("Accept", "*/*").header("Authorization", "ApiKey " + key.trim())
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) throw new IOException("Token request failed: HTTP " + r.statusCode() + " " + r.body()
                + "\n(Check the key is correct, unexpired and pasted without extra characters.)");
        String jwt = r.body().strip(); // the body is a raw JWT, not JSON
        long newExp = System.currentTimeMillis() / 1000 + 23 * 3600;
        try {
            String claim = Json.field(new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8), "exp");
            if (claim != null) newExp = (long) Double.parseDouble(claim);
        } catch (RuntimeException ignored) {}
        cfg.set("personal.token", jwt);
        cfg.set("personal.expires", String.valueOf(newExp));
        cfg.save();
        return jwt;
    }

    // ------------------------------------------------------------------ status / logout
    boolean loggedIn() {
        if ("personal".equals(cfg.mode())) return cfg.get("personal.key") != null;
        return "oauth1".equals(cfg.mode()) ? cfg.get("oauth1.token") != null : cfg.get("oauth2.access") != null || cfg.get("oauth2.refresh") != null;
    }

    void logout() {
        for (String k : List.of("oauth1.token", "oauth1.secret", "oauth2.access", "oauth2.refresh", "oauth2.expires", "personal.token", "personal.expires")) cfg.set(k, null);
        cfg.save();
    }

    private static String extractParam(String input, String name) {
        String s = input.trim();
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(q + 1);
        int h = s.indexOf('#');
        if (h >= 0) s = s.substring(0, h);
        if (!s.contains("=")) return s; // bare value pasted
        String v = parseForm(s).get(name);
        if (v == null) throw new IllegalArgumentException("No '" + name + "' found in: " + input);
        return v;
    }

    /** Small callback so Auth can ask the user questions without knowing about the REPL. */
    interface Prompt { String ask(String question) throws IOException; }
}
