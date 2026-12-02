package sos.storage;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal RFC-4180-ish CSV support: quotes, escaped quotes, embedded commas.
 *
 * The multi-catch in {@link #toInt} handles the two genuinely different ways a
 * numeric cell can be unusable - a null cell and a non-numeric one - with one
 * recovery path, since both mean "use the fallback".
 */
public final class Csv {

    private static final char SEP = ',';
    private static final char QUOTE = '"';

    private Csv() {
    }

    public static String join(Object... values) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                out.append(SEP);
            }
            out.append(escape(values[i] == null ? "" : String.valueOf(values[i])));
        }
        return out.toString();
    }

    public static String escape(String value) {
        if (value == null) {
            return "";
        }
        boolean needsQuote = value.indexOf(SEP) >= 0
                || value.indexOf(QUOTE) >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0
                || value.startsWith(" ")
                || value.endsWith(" ");
        if (!needsQuote) {
            return value;
        }
        return QUOTE + value.replace("\"", "\"\"") + QUOTE;
    }

    public static List<String> parse(String line) {
        List<String> cells = new ArrayList<>();
        if (line == null) {
            return cells;
        }
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == QUOTE) {
                    if (i + 1 < line.length() && line.charAt(i + 1) == QUOTE) {
                        cell.append(QUOTE);
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == QUOTE) {
                inQuotes = true;
            } else if (c == SEP) {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    /**
     * Parses an integer cell, falling back when the cell is empty or not a
     * number. Multi-catch, because a missing cell and a garbled cell both mean
     * the same thing to the caller: use the default.
     */
    public static int toInt(String value, int fallback) {
        try {
            if (value == null || value.trim().isEmpty()) {
                throw new NumberFormatException("blank cell");
            }
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException | NullPointerException recoverable) {
            return fallback;
        }
    }

    public static boolean toFlag(String value) {
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }
}
