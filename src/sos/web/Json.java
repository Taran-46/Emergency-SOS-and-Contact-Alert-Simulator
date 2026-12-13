package sos.web;

import java.util.Map;

/**
 * A small JSON serialiser for the dashboard.
 *
 * <p>The project ships no JSON library, so this class does the single job the
 * server needs: turn maps, lists, strings, numbers and booleans into
 * well-formed JSON, escaping the characters that would otherwise break the
 * document.
 *
 * <p>Only writing is supported. Requests arrive as {@code application/
 * x-www-form-urlencoded}, which the JDK already knows how to decode, so there
 * is no parser to get wrong.
 */
public final class Json {

    private Json() {
    }

    /** Serialises any supported value to a JSON string. */
    public static String write(Object value) {
        StringBuilder out = new StringBuilder(512);
        write(value, out);
        return out.toString();
    }

    /** Returns the value as a JSON string literal, quotes included. */
    public static String quote(String text) {
        StringBuilder out = new StringBuilder((text == null ? 0 : text.length()) + 2);
        writeString(text == null ? "" : text, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String text) {
            writeString(text, out);
        } else if (value instanceof Boolean
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Short
                || value instanceof Byte) {
            out.append(value);
        } else if (value instanceof Double number) {
            writeNumber(number.doubleValue(), out);
        } else if (value instanceof Float number) {
            writeNumber(number.doubleValue(), out);
        } else if (value instanceof Number number) {
            out.append(number);
        } else if (value instanceof Map<?, ?> map) {
            writeMap(map, out);
        } else if (value instanceof Iterable<?> items) {
            writeIterable(items, out);
        } else {
            writeString(String.valueOf(value), out);
        }
    }

    private static void writeMap(Map<?, ?> map, StringBuilder out) {
        out.append('{');
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            writeString(String.valueOf(entry.getKey()), out);
            out.append(':');
            write(entry.getValue(), out);
        }
        out.append('}');
    }

    private static void writeIterable(Iterable<?> items, StringBuilder out) {
        out.append('[');
        boolean first = true;
        for (Object item : items) {
            if (!first) {
                out.append(',');
            }
            first = false;
            write(item, out);
        }
        out.append(']');
    }

    private static void writeNumber(double number, StringBuilder out) {
        if (!Double.isFinite(number)) {
            // JSON has no NaN or Infinity; null is the conventional stand-in.
            out.append("null");
        } else if (number == Math.rint(number) && Math.abs(number) < 1e15) {
            out.append((long) number);
        } else {
            out.append(number);
        }
    }

    private static void writeString(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}