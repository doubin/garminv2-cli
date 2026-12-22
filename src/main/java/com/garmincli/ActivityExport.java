package com.garmincli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Finds activities by title over a date range (Personal API {@code activity-search}) and writes their metrics to CSV.
 */
final class ActivityExport {
    private ActivityExport() {}

    static final String SEARCH_PATH = "/activitylist-service/activities/search/activities";
    /** Default output folder, outside any git checkout (next to the CLI config). */
    static final Path EXPORT_DIR = Path.of(System.getProperty("user.home"), ".garmin-cli", "exports");
    private static final int PAGE = 100;
    private static final int MAX_PAGES = 200;

    /** A friendly column: Garmin-website-style header, the JSON key(s) it reads, and how to render the value. */
    private record Col(String header, String key, Fmt fmt) {}
    private enum Fmt { TEXT, KM, CLOCK, PACE_FROM_SPEED, WHOLE, DEC1, DEC2, TYPE }

    /** Same names/order as the Garmin Connect website CSV export. Missing source keys leave the cell blank. */
    private static final List<Col> COLS = List.of(
            new Col("Activity Type", "activityType.typeKey", Fmt.TYPE), new Col("Date", "startTimeLocal", Fmt.TEXT),
            new Col("Favorite", "favorite", Fmt.TEXT), new Col("Title", "activityName", Fmt.TEXT),
            new Col("Distance", "distance", Fmt.KM), new Col("Calories", "calories", Fmt.WHOLE),
            new Col("Time", "duration", Fmt.CLOCK), new Col("Avg HR", "averageHR", Fmt.WHOLE),
            new Col("Max HR", "maxHR", Fmt.WHOLE), new Col("Aerobic TE", "aerobicTrainingEffect", Fmt.DEC1),
            new Col("Avg Run Cadence", "averageRunningCadenceInStepsPerMinute", Fmt.WHOLE),
            new Col("Max Run Cadence", "maxRunningCadenceInStepsPerMinute", Fmt.WHOLE),
            new Col("Avg Pace", "averageSpeed", Fmt.PACE_FROM_SPEED), new Col("Best Pace", "maxSpeed", Fmt.PACE_FROM_SPEED),
            new Col("Total Ascent", "elevationGain", Fmt.WHOLE), new Col("Total Descent", "elevationLoss", Fmt.WHOLE),
            new Col("Avg Stride Length", "avgStrideLength", Fmt.DEC2), new Col("Avg Vertical Ratio", "avgVerticalRatio", Fmt.DEC2),
            new Col("Avg Vertical Oscillation", "avgVerticalOscillation", Fmt.DEC2),
            new Col("Avg Ground Contact Time", "avgGroundContactTime", Fmt.WHOLE),
            new Col("Avg GAP", "avgGradeAdjustedSpeed", Fmt.PACE_FROM_SPEED),
            new Col("Normalized Power (NP)", "normPower", Fmt.WHOLE), new Col("Training Stress Score", "trainingStressScore", Fmt.DEC1),
            new Col("Avg Power", "avgPower", Fmt.WHOLE), new Col("Max Power", "maxPower", Fmt.WHOLE),
            new Col("Steps", "steps", Fmt.WHOLE), new Col("Body Battery Drain", "differenceBodyBattery", Fmt.WHOLE),
            new Col("Min Temp", "minTemperature", Fmt.DEC1), new Col("Decompression", "decompressionTime", Fmt.TEXT),
            new Col("Best Lap Time", "fastestSplit_1000", Fmt.CLOCK), new Col("Number of Laps", "lapCount", Fmt.WHOLE),
            new Col("Max Temp", "maxTemperature", Fmt.DEC1), new Col("Moving Time", "movingDuration", Fmt.CLOCK),
            new Col("Elapsed Time", "elapsedDuration", Fmt.CLOCK), new Col("Min Elevation", "minElevation", Fmt.DEC1),
            new Col("Max Elevation", "maxElevation", Fmt.DEC1),
            new Col("Activity ID", "activityId", Fmt.TEXT), new Col("Duration (s)", "duration", Fmt.WHOLE));

    /** Everything fetched, plus the subset whose title matched. */
    record Found(List<Map<String, Object>> all, List<Map<String, Object>> hits) {}

    /** Parsed command options. */
    record Options(List<String> names, boolean contains, LocalDate from, LocalDate to, Path out, boolean verbose) {}

    /**
     * Parse "name=A,B name=C back=3m|from=..|to=.. match=contains out=file.csv".
     * {@code tokens} are the words after the command; "name" may be repeated and/or comma separated.
     */
    static Options parseArgs(List<String> tokens, LocalDate today) {
        List<String> names = new ArrayList<>();
        Map<String, String> a = new HashMap<>();
        boolean verbose = false;
        for (String t : tokens) {
            if (t.equals("-v") || t.equals("--verbose") || t.equalsIgnoreCase("verbose")) { verbose = true; continue; }
            int eq = t.indexOf('=');
            if (eq <= 0) throw new IllegalArgumentException("Expected key=value, got '" + t + "'");
            String k = t.substring(0, eq).toLowerCase(), v = t.substring(eq + 1);
            if (k.equals("name") || k.equals("names")) {
                for (String n : v.split(",")) if (!n.isBlank()) names.add(n.trim());
            } else if (k.equals("verbose")) verbose = !v.equalsIgnoreCase("false");
            else a.put(k, v);
        }
        if (names.isEmpty()) throw new IllegalArgumentException("At least one activity name is required: name=\"Morning Run,Parkrun\"");
        if (a.containsKey("back") && (a.containsKey("from") || a.containsKey("to")))
            throw new IllegalArgumentException("Use either back=<n>d|w|m|y or from=/to=, not both");

        LocalDate to = a.containsKey("to") ? date(a.get("to"), today) : today;
        LocalDate from = a.containsKey("from") ? date(a.get("from"), today) : back(a.getOrDefault("back", "30d"), today);
        if (from.isAfter(to)) throw new IllegalArgumentException("from (" + from + ") is after to (" + to + ")");

        String match = a.getOrDefault("match", "exact").toLowerCase();
        if (!match.equals("exact") && !match.equals("contains")) throw new IllegalArgumentException("match must be exact or contains");
        Path out = Path.of(a.getOrDefault("out", "activities.csv"));
        if (!out.isAbsolute()) out = EXPORT_DIR.resolve(out); // relative names go to ~/.garmin-cli/exports, outside the repo
        return new Options(names, match.equals("contains"), from, to, out, verbose);
    }

    /** "7d" = 7 days, "2w" = 2 weeks, "3m" = 3 calendar months, "1y" = 1 year, counted back from {@code today}. */
    static LocalDate back(String s, LocalDate today) {
        String t = s.trim().toLowerCase();
        if (!t.matches("\\d+[dwmy]")) throw new IllegalArgumentException("Bad back= value '" + s + "' (use e.g. 7d, 2w, 3m, 1y)");
        long n = Long.parseLong(t.substring(0, t.length() - 1));
        return switch (t.charAt(t.length() - 1)) {
            case 'd' -> today.minusDays(n);
            case 'w' -> today.minusWeeks(n);
            case 'm' -> today.minusMonths(n);
            default -> today.minusYears(n);
        };
    }

    private static LocalDate date(String s, LocalDate today) {
        String t = s.trim();
        if (t.equalsIgnoreCase("now") || t.equalsIgnoreCase("today")) return today;
        if (t.matches("\\d{4}-\\d{2}-\\d{2}")) return LocalDate.parse(t);
        if (t.matches("\\d+[dwmy]")) return back(t, today);
        return LocalDate.ofInstant(java.time.Instant.ofEpochSecond(TimeUtil.parse(t)), ZoneOffset.UTC);
    }

    /**
     * Fetch every activity in the range and keep those whose title matches. Pages until the server returns an
     * empty page (it may return fewer than {@code limit} rows per page, so a short page is NOT the end).
     */
    static Found fetch(GarminClient client, Options o, java.util.function.Consumer<String> log) throws IOException, InterruptedException {
        List<Map<String, Object>> all = new ArrayList<>(), hits = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int start = 0;
        for (int page = 1; page <= MAX_PAGES; page++) {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("start", String.valueOf(start));
            q.put("limit", String.valueOf(PAGE));
            q.put("startDate", o.from().toString());
            q.put("endDate", o.to().toString());
            log.accept("Page " + page + ": GET " + SEARCH_PATH + " " + q);
            GarminClient.Result r = client.send("GET", SEARCH_PATH, q, null);
            log.accept("Page " + page + ": HTTP " + r.status() + ", " + r.body().length + " bytes");
            if (r.status() / 100 != 2) throw new IOException("HTTP " + r.status() + " from activity search: " + r.text());
            if (r.body().length == 0) break;
            Object root = Csv.parse(r.text());
            if (!(root instanceof List<?> list)) throw new IOException("Unexpected activity-search response (not a JSON array)");
            int fresh = 0;
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) continue;
                @SuppressWarnings("unchecked") Map<String, Object> act = (Map<String, Object>) m;
                String id = str(act.get("activityId"));
                if (!id.isEmpty() && !seen.add(id)) continue; // overlapping pages
                fresh++;
                all.add(act);
                boolean hit = matches(o, str(act.get("activityName")));
                if (hit) hits.add(act);
                log.accept("  " + str(act.get("startTimeLocal")) + "  \"" + str(act.get("activityName")) + "\"  -> " + (hit ? "MATCH" : "skip"));
            }
            log.accept("Page " + page + ": " + list.size() + " returned, " + fresh + " new, " + hits.size() + " matched so far");
            if (list.isEmpty() || fresh == 0) break;
            start += list.size();
        }
        hits.sort(Comparator.comparing(m -> str(m.get("startTimeLocal"))));
        return new Found(all, hits);
    }

    static boolean matches(Options o, String title) {
        if (title == null) return false;
        String t = norm(title);
        for (String n : o.names()) {
            String w = norm(n);
            if (w.isEmpty()) continue;
            if (o.contains() ? t.contains(w) : t.equals(w)) return true;
        }
        return false;
    }

    /** Trim leading/trailing whitespace (incl. non-breaking and other Unicode spaces) and ignore case. */
    static String norm(String s) {
        int a = 0, b = s.length();
        while (a < b && isSpace(s.charAt(a))) a++;
        while (b > a && isSpace(s.charAt(b - 1))) b--;
        return s.substring(a, b).toLowerCase(Locale.ROOT);
    }

    private static boolean isSpace(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF'; }

    /** Friendly Garmin-style columns first, then every other field Garmin returned as "raw.<field>". */
    static String toCsv(List<Map<String, Object>> acts) {
        List<Map<String, String>> flat = new ArrayList<>();
        Set<String> rawKeys = new LinkedHashSet<>();
        for (Map<String, Object> m : acts) {
            Map<String, String> f = new LinkedHashMap<>();
            Csv.flatten("", m, f);
            flat.add(f);
            rawKeys.addAll(f.keySet());
        }
        List<String> header = new ArrayList<>();
        for (Col c : COLS) header.add(c.header());
        for (String k : rawKeys) header.add("raw." + k);

        List<List<String>> rows = new ArrayList<>();
        for (Map<String, String> f : flat) {
            List<String> row = new ArrayList<>();
            for (Col c : COLS) row.add(render(c, f.get(c.key())));
            for (String k : rawKeys) row.add(f.getOrDefault(k, ""));
            rows.add(row);
        }
        return Csv.write(header, rows);
    }

    private static String render(Col c, String v) {
        if (v == null || v.isEmpty()) return "";
        double d = num(v);
        return switch (c.fmt()) {
            case TEXT, TYPE -> v;
            case KM -> d > 0 ? String.format(Locale.ROOT, "%.2f", d / 1000) : "";
            case CLOCK -> clock(d);
            case PACE_FROM_SPEED -> d > 0 ? pace(1000 / d) : "";
            case WHOLE -> d != 0 ? String.format(Locale.ROOT, "%.0f", d) : "0".equals(v) ? "0" : v;
            case DEC1 -> String.format(Locale.ROOT, "%.1f", d);
            case DEC2 -> String.format(Locale.ROOT, "%.2f", d);
        };
    }

    /** Insert a timestamp before the extension so every run writes a new file (never overwrites). */
    static Path uniquePath(Path out, java.time.LocalDateTime now) {
        String name = out.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : ".csv";
        String stamp = now.format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path dir = out.toAbsolutePath().getParent();
        Path p = dir.resolve(base + "-" + stamp + ext);
        for (int i = 2; Files.exists(p); i++) p = dir.resolve(base + "-" + stamp + "-" + i + ext);
        return p;
    }

    private static String clock(double s) {
        if (s <= 0) return "";
        long t = Math.round(s);
        return String.format(Locale.ROOT, "%d:%02d:%02d", t / 3600, t % 3600 / 60, t % 60);
    }

    private static String pace(double secPerKm) {
        long t = Math.round(secPerKm);
        return String.format(Locale.ROOT, "%d:%02d", t / 60, t % 60);
    }

    private static String whole(Object o) { double d = num(o); return d > 0 ? String.format(Locale.ROOT, "%.0f", d) : ""; }

    private static double num(Object o) {
        try { return o == null ? 0 : Double.parseDouble(o.toString()); } catch (NumberFormatException e) { return 0; }
    }

    private static String str(Object o) { return o == null ? "" : o.toString(); }

    static void write(Path out, String csv) throws IOException {
        Path parent = out.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(out, csv);
    }
}
