package com.garmincli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/** Interactive terminal shell for the Garmin Connect Developer Program APIs. */
public final class Main {
    private final Config cfg = new Config();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final Auth auth = new Auth(cfg, http);
    private final GarminClient client = new GarminClient(cfg, http, auth);
    private final Webhook webhook = new Webhook();
    private final BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

    public static void main(String[] args) throws Exception {
        Main m = new Main();
        if (args.length > 0) { m.dispatch(String.join(" ", args)); return; } // one-shot mode
        m.repl();
    }

    // ------------------------------------------------------------------ REPL
    private void repl() throws IOException {
        System.out.println("Garmin API CLI  -  type 'help' for commands, 'endpoints' to browse, 'quit' to exit.");
        if (cfg.get("client.id") == null) System.out.println("First time? Run 'setup' to enter your Garmin consumer key/secret.");
        while (true) {
            System.out.print("garmin" + (auth.loggedIn() ? "*" : "") + "> ");
            System.out.flush();
            String line = in.readLine();
            if (line == null) break;
            line = line.trim();
            if (line.isEmpty()) continue;
            if (line.equals("quit") || line.equals("exit")) break;
            dispatch(line);
        }
        webhook.stop();
    }

    private void dispatch(String line) {
        List<String> t = tokenize(line);
        try {
            switch (t.get(0).toLowerCase()) {
                case "help", "?" -> { if (t.size() > 1 && t.get(1).toLowerCase().startsWith("act")) helpActivities(); else help(); }
                case "setup" -> setup();
                case "config" -> config(t);
                case "auth" -> authCmd(t);
                case "endpoints", "ls" -> endpoints(t.size() > 1 ? t.get(1) : null);
                case "call", "c" -> call(t);
                case "raw" -> raw(t);
                case "activities", "acts" -> activities(t);
                case "webhook" -> webhookCmd(t);
                default -> System.out.println("Unknown command '" + t.get(0) + "'. Type 'help'.");
            }
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
            if (System.getenv("GARMIN_DEBUG") != null) e.printStackTrace();
        }
    }

    private void help() {
        System.out.println("""
                Commands
                  setup                           choose auth mode (personal | oauth2 | oauth1) and enter credentials
                  config [set <key> <value>]      show or change settings (keys: client.id client.secret auth.mode
                                                  oauth.redirect api.base ...)
                  auth login [oauth1|oauth2]      authorize this app against a Garmin user account
                  auth status | auth logout
                  endpoints [group]               list endpoints (groups: User Health Activity Backfill Training
                                                  Courses "Women's Health")
                  call <name|number> [k=v ...]    call an endpoint; missing inputs are prompted for
                                                    from=7d to=now      time range (24h, 7d, 2026-12-01, epoch, ISO)
                                                    id=123              path parameter
                                                    body=@file.json     request body (or inline JSON)
                                                    out=result.json     also save the response to a file
                                                                        (use out=result.csv to convert JSON to CSV)
                  raw <METHOD> <path> [k=v ...] [body=...] [out=...]
                                                  hit any URL/path not in the catalog
                  activities name=<title[,title...]> [back=30d | from=<date> to=<date>] [match=exact|contains] [out=file.csv] [verbose]
                                                  find activities by title and export time, distance, pace, HR,
                                                  calories, elevation to CSV (Personal API mode). Run 'help activities'.
                  webhook start <port> | stop     receive Garmin push notifications locally
                  quit
                """);
    }

    private void helpActivities() {
        System.out.println("""
                activities - export activities with matching titles to CSV   (alias: acts; Personal API mode only)

                Usage
                  activities name=<title>[,<title>...] [name=<title>] [back=<n>d|w|m|y] [from=<date>] [to=<date>]
                             [match=exact|contains] [out=<file.csv>] [verbose]

                Options
                  name=      activity title(s) to find; comma-separate or repeat. Quote titles containing spaces:
                             name="Morning Run,Lunch Ride". Required.
                  back=      look back from today: 7d = 7 days, 2w = 2 weeks, 3m = 3 months, 1y = 1 year.
                  from= to=  explicit range (yyyy-MM-dd; also accepts 7d / 3m / now). 'to' defaults to today.
                             Use back= OR from=/to=, not both. Default when omitted: back=30d.
                  match=     exact (default, case-insensitive, whole title) or contains (substring).
                  verbose    also log page requests, HTTP status, every activity checked and the titles seen (-v / verbose=true).
                  out=       CSV base name (default activities.csv), saved in
                             ~/.garmin-cli/exports/ (outside git) unless you give an absolute path. A timestamp is added to every run, e.g.
                             activities-20261222-101500.csv, so files are never overwritten.

                CSV columns
                  The Garmin website export columns (Activity Type, Date, Favorite, Title, Distance (km), Calories,
                  Time, Avg HR ... Max Elevation), then Activity ID and Duration (s), then every other field Garmin
                  returns for the activity as raw.<field> columns. Fields the API does not supply are blank.
                  Rows are sorted oldest first. Paces are min/km. Titles match ignoring case and leading/trailing spaces.

                Examples
                  activities name="Morning Run" back=7d                       last 7 days
                  activities name="Morning Run" name=Parkrun back=3m out=runs.csv   same titles, last 3 months
                  activities name="Morning Run,Lunch Ride" from=2026-10-01 to=2026-12-01 out=q4.csv
                  activities name=park match=contains back=1y                 any title containing 'park'
                  ./gradlew run --console=plain --args='activities name="Morning Run" back=3m out=runs.csv'
                """);
    }

    private void activities(List<String> t) throws Exception {
        if (t.size() < 2) { helpActivities(); return; }
        requireLogin();
        if (!"personal".equals(cfg.mode()))
            throw new IllegalStateException("'activities' uses the Personal API; switch with: config set auth.mode personal");
        ActivityExport.Options o = ActivityExport.parseArgs(t.subList(1, t.size()), LocalDate.now(ZoneOffset.UTC));
        java.util.function.Consumer<String> info = msg -> System.out.println("[activities] " + msg);
        java.util.function.Consumer<String> debug = o.verbose() ? info : msg -> {};
        info.accept("Searching " + o.from() + " -> " + o.to() + " for " + o.names() + " (" + (o.contains() ? "contains" : "exact") + " match)");
        long t0 = System.currentTimeMillis();
        ActivityExport.Found f = ActivityExport.fetch(client, o, debug);
        debug.accept("Found " + f.all().size() + " activities in range, " + f.hits().size() + " match (" + (System.currentTimeMillis() - t0) + " ms)");
        if (f.hits().size() < f.all().size()) {
            Map<String, Integer> titles = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Map<String, Object> m : f.all()) titles.merge(String.valueOf(m.get("activityName")).strip(), 1, Integer::sum);
            debug.accept("Titles in range: " + titles);
        }
        Path file = ActivityExport.uniquePath(o.out(), java.time.LocalDateTime.now());
        debug.accept("Building CSV (" + f.hits().size() + " rows)...");
        ActivityExport.write(file, ActivityExport.toCsv(f.hits()));
        info.accept("Saved " + f.hits().size() + " record" + (f.hits().size() == 1 ? "" : "s") + " to " + file.toAbsolutePath());
    }

    // ------------------------------------------------------------------ setup / config / auth
    private void setup() throws IOException {
        String mode = ask("Auth mode: personal (Personal API Key) | oauth2 | oauth1 (partner apps)", cfg.mode());
        cfg.set("auth.mode", mode);
        if (mode.equals("personal")) {
            cfg.set("personal.key", ask("Personal API Key", cfg.get("personal.key")));
        } else {
            cfg.set("client.id", ask("Consumer key / client id", cfg.get("client.id")));
            cfg.set("client.secret", ask("Consumer secret / client secret", cfg.get("client.secret")));
            cfg.set("oauth.redirect", ask("Redirect/callback URI registered with Garmin (oauth1: 'oob' ok)", cfg.get("oauth.redirect", "oob")));
        }
        cfg.save();
        System.out.println("Saved to " + Config.FILE + ". Now run: auth login");
    }

    private void config(List<String> t) {
        if (t.size() >= 4 && t.get(1).equals("set")) {
            cfg.set(t.get(2), String.join(" ", t.subList(3, t.size())));
            cfg.save();
            System.out.println("Saved " + t.get(2));
            return;
        }
        System.out.println("File: " + Config.FILE);
        for (String k : List.of("auth.mode", "personal.key", "client.id", "client.secret", "oauth.redirect", "api.base"))
            System.out.printf("  %-16s %s%n", k, mask(k, cfg.get(k, k.equals("auth.mode") ? cfg.mode() : k.equals("api.base") ? cfg.apiBase() : "(unset)")));
        System.out.println("  logged in        " + auth.loggedIn());
    }

    private void requireLogin() {
        if (!auth.loggedIn()) throw new IllegalStateException("Not logged in. Run 'setup' then 'auth login' first.");
    }

    private static String mask(String k, String v) {
        return (k.contains("secret") || k.equals("personal.key")) && !v.equals("(unset)") && v.length() > 4 ? v.substring(0, 2) + "****" + v.substring(v.length() - 2) : v;
    }

    private void authCmd(List<String> t) throws Exception {
        String sub = t.size() > 1 ? t.get(1) : "status";
        switch (sub) {
            case "login" -> {
                if (t.size() > 2) { cfg.set("auth.mode", t.get(2)); cfg.save(); }
                switch (cfg.mode()) {
                    case "personal" -> { auth.personalToken(true); System.out.println("API key accepted; 24h access token obtained (it renews automatically)."); }
                    case "oauth1" -> auth.loginOAuth1(this::ask);
                    default -> auth.loginOAuth2(this::ask);
                }
            }
            case "logout" -> { auth.logout(); System.out.println("Tokens removed."); }
            default -> System.out.println("Mode: " + cfg.mode() + ", logged in: " + auth.loggedIn());
        }
    }

    // ------------------------------------------------------------------ endpoints / call
    private void endpoints(String group) {
        String last = "";
        for (int i = 0; i < Catalog.ALL.size(); i++) {
            Catalog.Endpoint e = Catalog.ALL.get(i);
            if (group != null && !group.equalsIgnoreCase("all") && !e.group().toLowerCase().contains(group.toLowerCase())) continue;
            if (group == null && e.personal() != "personal".equals(cfg.mode())) continue; // default: only this mode's endpoints
            if (!e.group().equals(last)) { System.out.println("\n== " + e.group()); last = e.group(); }
            System.out.printf("%3d  %-6s %-28s %s%s%n", i + 1, e.method(), e.name(), e.desc(), e.verified() ? "" : "  [path unverified]");
        }
        System.out.println("\nShowing " + ("personal".equals(cfg.mode()) ? "Personal API" : "partner API") + " endpoints (use 'endpoints all' for everything).");
        System.out.println("Use: call <name|number>   e.g. call " + ("personal".equals(cfg.mode()) ? "sleep-summaries from=7d" : "dailies from=24h"));
    }

    private void call(List<String> t) throws Exception {
        if (t.size() < 2) { endpoints(null); return; }
        Catalog.Endpoint e = Catalog.find(t.get(1));
        if (e == null) { System.out.println("No endpoint '" + t.get(1) + "'. Try 'endpoints'."); return; }
        requireLogin();
        if (e.personal() != "personal".equals(cfg.mode()))
            throw new IllegalStateException(e.name() + " is a " + (e.personal() ? "Personal API" : "partner API") + " endpoint; switch with: config set auth.mode " + (e.personal() ? "personal" : "oauth2"));
        Map<String, String> a = kv(t, 2);

        String path = e.path();
        for (String p : e.pathParams()) {
            String dv = dateValue(p, a, true);
            path = path.replace("{" + p + "}", Auth.enc(dv != null ? dv : required(a, p, e.name())));
        }

        Map<String, String> q = new LinkedHashMap<>();
        if (e.range() != Catalog.Range.NONE) {
            boolean up = e.range() == Catalog.Range.UPLOAD;
            String defFrom = up ? "24h" : "7d";
            String fromStr = a.containsKey("from") ? a.get("from") : ask("from (24h, 7d, 2026-12-01, epoch...)", defFrom);
            long from = TimeUtil.parse(fromStr);
            long to = TimeUtil.parse(a.getOrDefault("to", "now"));
            if (up && to - from > 86400) System.out.println("Warning: Garmin limits upload-time queries to 24h; this may be rejected.");
            if (!up && to - from > 90L * 86400) System.out.println("Warning: Garmin limits backfill requests to 90 days; this may be rejected.");
            q.put(up ? "uploadStartTimeInSeconds" : "summaryStartTimeInSeconds", String.valueOf(from));
            q.put(up ? "uploadEndTimeInSeconds" : "summaryEndTimeInSeconds", String.valueOf(to));
            System.out.println("Range: " + TimeUtil.fmt(from) + " -> " + TimeUtil.fmt(to));
        }
        for (String raw : e.queryParams()) { // a leading "!" marks a required parameter
            boolean req = raw.startsWith("!");
            String p = raw.replace("!", "");
            String dv = dateValue(p, a, req);
            String v = dv != null ? dv
                    : a.containsKey(p) ? a.get(p)
                    : req ? required(a, p, e.name())
                    : a.isEmpty() ? ask(p + " (optional, Enter to skip)", null) : null;
            if (v != null && !v.isBlank()) q.put(p, v);
        }
        String body = null;
        if (e.body()) body = readBody(a.containsKey("body") ? a.get("body") : ask("JSON body (inline or @file.json)", null));

        if (e.method().equals("DELETE") && !a.containsKey("yes")) {
            String ok = ask("DELETE " + path + " - type 'yes' to confirm", "no");
            if (!ok.equalsIgnoreCase("yes")) { System.out.println("Cancelled."); return; }
        }
        show(client.send(e.method(), path, q, body), e.name(), a.get("out"));
    }

    private void raw(List<String> t) throws Exception {
        if (t.size() < 3) { System.out.println("Usage: raw <METHOD> <path-or-url> [k=v ...] [body=...] [out=file]"); return; }
        requireLogin();
        Map<String, String> a = kv(t, 3);
        String body = a.containsKey("body") ? readBody(a.remove("body")) : null;
        String out = a.remove("out");
        show(client.send(t.get(1), t.get(2), a, body), "raw", out);
    }

    private void show(GarminClient.Result r, String label, String out) throws IOException {
        System.out.println("HTTP " + r.status());
        if (r.status() == 202) System.out.println("(Accepted: Garmin will deliver this data asynchronously to your registered webhook.)");
        if (r.body().length == 0) return;
        if (r.isText()) {
            String txt = r.text();
            String pretty = Json.looksLikeJson(txt) ? Json.pretty(txt) : txt;
            System.out.println(pretty);
            if (out != null) {
                boolean csv = out.toLowerCase().endsWith(".csv") && Json.looksLikeJson(txt);
                String content;
                try {
                    content = csv ? Csv.fromJson(txt) : pretty;
                } catch (IllegalArgumentException e) {
                    System.out.println("CSV conversion failed (" + e.getMessage() + "); saving raw JSON instead.");
                    content = pretty;
                }
                Files.writeString(Path.of(out), content);
                System.out.println("Saved to " + out);
            }
        } else {
            String ext = r.contentType() != null && r.contentType().contains("zip") ? ".zip" : ".bin";
            Path f = Path.of(out != null ? out : "garmin-" + label + "-" + System.currentTimeMillis() + ext);
            Files.write(f, r.body());
            System.out.println("Binary response (" + r.contentType() + ", " + r.body().length + " bytes) saved to " + f);
        }
    }

    // ------------------------------------------------------------------ webhook
    private void webhookCmd(List<String> t) throws IOException {
        String sub = t.size() > 1 ? t.get(1) : "";
        switch (sub) {
            case "start" -> webhook.start(t.size() > 2 ? Integer.parseInt(t.get(2)) : 8080, Path.of("garmin-webhook.log"));
            case "stop" -> webhook.stop();
            default -> System.out.println("Usage: webhook start <port> | webhook stop   (running: " + webhook.running() + ")");
        }
    }

    // ------------------------------------------------------------------ input helpers
    private String ask(String question) throws IOException { return ask(question, null); }

    private String ask(String question, String def) throws IOException {
        System.out.print(question + (def != null && !def.isEmpty() ? " [" + def + "]" : "") + ": ");
        System.out.flush();
        String s = in.readLine();
        if (s == null) throw new IOException("Input closed");
        s = s.trim();
        return s.isEmpty() && def != null ? def : s;
    }

    /**
     * Date-valued parameters (start_date/startDate <- from=, end_date/endDate <- to=, calendar_date/date <- date=).
     * Returns null if {@code name} is not a date parameter, "" if it is one but has no value, else yyyy-MM-dd (UTC).
     */
    private String dateValue(String name, Map<String, String> a, boolean required) throws IOException {
        String argKey, def;
        switch (name) {
            case "start_date", "startDate" -> { argKey = "from"; def = "7d"; }
            case "end_date", "endDate" -> { argKey = "to"; def = "now"; }
            case "calendar_date", "date", "todayDate" -> { argKey = "date"; def = "now"; }
            default -> { return null; }
        }
        String v = a.containsKey(name) ? a.get(name) : a.get(argKey);
        if (v == null && argKey.equals("to")) v = required ? def : null;       // end defaults to now, no prompt
        if (v == null && required) v = ask(name + " (2026-12-01, 7d, now)", def);
        if (v == null || v.isBlank()) return "";
        return LocalDate.ofInstant(Instant.ofEpochSecond(TimeUtil.parse(v)), ZoneOffset.UTC).toString();
    }

    private String required(Map<String, String> a, String key, String ctx) throws IOException {
        String v = a.get(key);
        if (v == null || v.isBlank()) v = ask(key + " (required for " + ctx + ")", null);
        if (v.isBlank()) throw new IllegalArgumentException(key + " is required");
        return v;
    }

    private static String readBody(String b) throws IOException {
        if (b == null || b.isBlank()) throw new IllegalArgumentException("A JSON body is required");
        return b.startsWith("@") ? Files.readString(Path.of(b.substring(1))) : b;
    }

    private static Map<String, String> kv(List<String> t, int from) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = from; i < t.size(); i++) {
            String s = t.get(i);
            int eq = s.indexOf('=');
            if (eq > 0) m.put(s.substring(0, eq), s.substring(eq + 1));
            else m.put(s, "true");
        }
        return m;
    }

    /** Whitespace split that honours '...' and "..." quoting (so inline JSON bodies work). */
    static List<String> tokenize(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        boolean any = false;
        for (char c : s.toCharArray()) {
            if (quote != 0) { if (c == quote) quote = 0; else cur.append(c); }
            else if (c == '"' || c == '\'') { quote = c; any = true; }
            else if (Character.isWhitespace(c)) { if (cur.length() > 0 || any) { out.add(cur.toString()); cur.setLength(0); any = false; } }
            else cur.append(c);
        }
        if (cur.length() > 0 || any) out.add(cur.toString());
        return out;
    }
}
