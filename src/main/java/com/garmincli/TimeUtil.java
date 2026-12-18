package com.garmincli;

import java.time.*;

/** Parses human-friendly times into epoch seconds (UTC). */
final class TimeUtil {
    private TimeUtil() {}

    /**
     * Accepts: "now", "24h"/"7d"/"30m" (ago), epoch seconds, yyyy-MM-dd (UTC midnight),
     * yyyy-MM-ddTHH:mm[:ss] (UTC) or a full ISO instant.
     */
    static long parse(String s) {
        String t = s.trim();
        long now = Instant.now().getEpochSecond();
        if (t.equalsIgnoreCase("now")) return now;
        if (t.matches("\\d{9,}")) return Long.parseLong(t);
        if (t.matches("\\d+[mhdw]")) {
            long n = Long.parseLong(t.substring(0, t.length() - 1));
            long unit = switch (t.charAt(t.length() - 1)) {
                case 'm' -> 60L;
                case 'h' -> 3600L;
                case 'd' -> 86400L;
                default -> 7 * 86400L;
            };
            return now - n * unit;
        }
        if (t.matches("\\d{4}-\\d{2}-\\d{2}")) return LocalDate.parse(t).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        if (t.endsWith("Z") || t.contains("+")) return Instant.parse(t).getEpochSecond();
        return LocalDateTime.parse(t).toEpochSecond(ZoneOffset.UTC);
    }

    static String fmt(long epoch) { return Instant.ofEpochSecond(epoch).toString(); }
}
