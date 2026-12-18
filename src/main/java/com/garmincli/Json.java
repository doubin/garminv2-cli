package com.garmincli;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tiny dependency-free JSON helpers: pretty printer and flat field extraction. */
final class Json {
    private Json() {}

    static String pretty(String json) {
        StringBuilder out = new StringBuilder();
        int indent = 0;
        boolean inStr = false, esc = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inStr) {
                out.append(c);
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
                continue;
            }
            switch (c) {
                case '"' -> { inStr = true; out.append(c); }
                case '{', '[' -> {
                    // keep empty containers compact
                    int j = i + 1;
                    while (j < json.length() && Character.isWhitespace(json.charAt(j))) j++;
                    char close = c == '{' ? '}' : ']';
                    if (j < json.length() && json.charAt(j) == close) {
                        out.append(c).append(close);
                        i = j;
                    } else {
                        out.append(c).append('\n').append("  ".repeat(++indent));
                    }
                }
                case '}', ']' -> out.append('\n').append("  ".repeat(Math.max(0, --indent))).append(c);
                case ',' -> out.append(",\n").append("  ".repeat(indent));
                case ':' -> out.append(": ");
                default -> { if (!Character.isWhitespace(c)) out.append(c); }
            }
        }
        return out.toString();
    }

    /** Extract a top-level-ish string or number field value ("name": "x" or "name": 123). */
    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(name) + "\"\\s*:\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([-0-9.]+))").matcher(json);
        if (!m.find()) return null;
        return m.group(1) != null ? m.group(1) : m.group(2);
    }

    static boolean looksLikeJson(String s) {
        String t = s.stripLeading();
        return t.startsWith("{") || t.startsWith("[");
    }
}
