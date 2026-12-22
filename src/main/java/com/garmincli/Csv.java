package com.garmincli;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dependency-free JSON to CSV converter.
 *
 * <ul>
 *   <li>A top-level array becomes one row per element; a top-level object becomes a single row.</li>
 *   <li>Nested objects are flattened into dot-separated columns ({@code summary.steps}).</li>
 *   <li>Nested arrays use index columns ({@code samples[0].value}).</li>
 *   <li>The header is the union of all keys, in first-seen order; missing values are left empty.</li>
 *   <li>Output follows RFC 4180: cells with commas, quotes or line breaks are quoted; lines end in CRLF.</li>
 * </ul>
 */
final class Csv {
    private Csv() {}

    /** Convert a JSON document (object or array) to CSV text. Throws IllegalArgumentException on invalid JSON. */
    static String fromJson(String json) {
        Object root = new Parser(json).parseDocument();
        List<?> items = root instanceof List<?> list ? list : Collections.singletonList(root);

        Set<String> header = new LinkedHashSet<>();
        List<Map<String, String>> rows = new ArrayList<>();
        for (Object item : items) {
            Map<String, String> row = new LinkedHashMap<>();
            flatten("", item, row);
            header.addAll(row.keySet());
            rows.add(row);
        }

        StringBuilder out = new StringBuilder();
        appendLine(out, header);
        for (Map<String, String> row : rows) {
            List<String> cells = new ArrayList<>(header.size());
            for (String column : header) cells.add(row.getOrDefault(column, ""));
            appendLine(out, cells);
        }
        return out.toString();
    }

    /** Parse JSON into Maps / Lists / Strings (numbers and booleans as text; null stays null). */
    static Object parse(String json) { return new Parser(json).parseDocument(); }

    /** Render a header and rows as RFC 4180 CSV text. */
    static String write(List<String> header, List<List<String>> rows) {
        StringBuilder out = new StringBuilder();
        appendLine(out, header);
        for (List<String> r : rows) appendLine(out, r);
        return out.toString();
    }

    // ------------------------------------------------------------------ flattening

    static void flatten(String prefix, Object value, Map<String, String> out) {
        if (value instanceof Map<?, ?> map) {
            if (map.isEmpty()) { if (!prefix.isEmpty()) out.put(prefix, ""); return; }
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String key = String.valueOf(e.getKey());
                flatten(prefix.isEmpty() ? key : prefix + "." + key, e.getValue(), out);
            }
        } else if (value instanceof List<?> list) {
            if (list.isEmpty()) { if (!prefix.isEmpty()) out.put(prefix, ""); return; }
            for (int i = 0; i < list.size(); i++) flatten(prefix + "[" + i + "]", list.get(i), out);
        } else {
            out.put(prefix.isEmpty() ? "value" : prefix, value == null ? "" : value.toString());
        }
    }

    // ------------------------------------------------------------------ CSV writing

    private static void appendLine(StringBuilder out, Iterable<String> cells) {
        boolean first = true;
        for (String cell : cells) {
            if (!first) out.append(',');
            first = false;
            out.append(escape(cell));
        }
        out.append("\r\n");
    }

    private static String escape(String cell) {
        boolean needsQuotes = cell.indexOf(',') >= 0 || cell.indexOf('"') >= 0
                || cell.indexOf('\n') >= 0 || cell.indexOf('\r') >= 0;
        return needsQuotes ? '"' + cell.replace("\"", "\"\"") + '"' : cell;
    }

    // ------------------------------------------------------------------ minimal JSON parser

    /** Objects become LinkedHashMap, arrays ArrayList; strings, numbers and booleans become their text; null stays null. */
    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) { this.s = s; }

        Object parseDocument() {
            Object v = value();
            skipWs();
            if (i < s.length()) throw error("Unexpected content after JSON document");
            return v;
        }

        private Object value() {
            skipWs();
            if (i >= s.length()) throw error("Unexpected end of JSON");
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> literal("true", "true");
                case 'f' -> literal("false", "false");
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            i++; // {
            skipWs();
            if (peek() == '}') { i++; return map; }
            while (true) {
                skipWs();
                if (peek() != '"') throw error("Expected a string key");
                String key = string();
                skipWs();
                expect(':');
                map.put(key, value());
                skipWs();
                if (peek() == ',') { i++; continue; }
                expect('}');
                return map;
            }
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            i++; // [
            skipWs();
            if (peek() == ']') { i++; return list; }
            while (true) {
                list.add(value());
                skipWs();
                if (peek() == ',') { i++; continue; }
                expect(']');
                return list;
            }
        }

        private String string() {
            StringBuilder sb = new StringBuilder();
            i++; // opening quote
            while (true) {
                if (i >= s.length()) throw error("Unterminated string");
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c != '\\') { sb.append(c); continue; }
                if (i >= s.length()) throw error("Unterminated escape");
                char e = s.charAt(i++);
                switch (e) {
                    case '"', '\\', '/' -> sb.append(e);
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 4 > s.length()) throw error("Bad unicode escape");
                        try { sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); }
                        catch (NumberFormatException ex) { throw error("Bad unicode escape"); }
                        i += 4;
                    }
                    default -> throw error("Bad escape \\" + e);
                }
            }
        }

        private String number() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (i == start) throw error("Unexpected character '" + s.charAt(i) + "'");
            return s.substring(start, i);
        }

        private String literal(String word, String result) {
            if (!s.startsWith(word, i)) throw error("Unexpected token");
            i += word.length();
            return result;
        }

        private void skipWs() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        private char peek() { return i < s.length() ? s.charAt(i) : '\0'; }

        private void expect(char c) {
            if (peek() != c) throw error("Expected '" + c + "'");
            i++;
        }

        private IllegalArgumentException error(String msg) {
            return new IllegalArgumentException("Invalid JSON: " + msg + " at position " + i);
        }
    }
}
