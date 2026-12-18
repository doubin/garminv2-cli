package com.garmincli;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Properties;

/**
 * Persistent settings + tokens in ~/.garmin-cli/config.properties (chmod 600).
 * GARMIN_CLIENT_ID / GARMIN_CLIENT_SECRET env vars override stored values.
 */
final class Config {
    static final Path DIR = Path.of(System.getProperty("user.home"), ".garmin-cli");
    static final Path FILE = DIR.resolve("config.properties");

    private final Properties p = new Properties();

    Config() {
        if (Files.exists(FILE)) {
            try (InputStream in = Files.newInputStream(FILE)) {
                p.load(in);
            } catch (IOException e) {
                System.err.println("Could not read " + FILE + ": " + e.getMessage());
            }
        }
    }

    String get(String k, String def) {
        String env = switch (k) {
            case "client.id" -> System.getenv("GARMIN_CLIENT_ID");
            case "client.secret" -> System.getenv("GARMIN_CLIENT_SECRET");
            default -> null;
        };
        if (env != null && !env.isBlank()) return env;
        return p.getProperty(k, def);
    }

    String get(String k) { return get(k, null); }

    void set(String k, String v) {
        if (v == null) p.remove(k); else p.setProperty(k, v);
    }

    void save() {
        try {
            Files.createDirectories(DIR);
            try (OutputStream out = Files.newOutputStream(FILE)) {
                p.store(out, "garmin-cli settings and tokens - keep private");
            }
            try { Files.setPosixFilePermissions(FILE, PosixFilePermissions.fromString("rw-------")); }
            catch (UnsupportedOperationException ignored) {}
        } catch (IOException e) {
            System.err.println("Could not save " + FILE + ": " + e.getMessage());
        }
    }

    // ---- endpoints (overridable because Garmin has changed these over time) ----
    String personalBase()   { return get("personal.base", "https://personal.connectapi.garmin.com"); }
    String apiBase() {
        String o = get("api.base");
        if (o != null) return o;
        return "personal".equals(mode()) ? personalBase() : "https://apis.garmin.com";
    }
    String oauth1RequestUrl() { return get("oauth1.request.url", "https://connectapi.garmin.com/oauth-service/oauth/request_token"); }
    String oauth1AuthUrl()    { return get("oauth1.authorize.url", "https://connect.garmin.com/oauthConfirm"); }
    String oauth1AccessUrl()  { return get("oauth1.access.url", "https://connectapi.garmin.com/oauth-service/oauth/access_token"); }
    String oauth2AuthUrl()    { return get("oauth2.authorize.url", "https://connect.garmin.com/oauth2Confirm"); }
    String oauth2TokenUrl()   { return get("oauth2.token.url", "https://diauth.garmin.com/di-oauth2-service/oauth/token"); }

    String mode() { return get("auth.mode", "oauth2"); }
}
