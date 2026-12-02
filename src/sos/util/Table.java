package sos.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Fixed-width console table. Column widths are computed from the widest cell,
 * and ANSI colour codes are ignored when measuring.
 */
public class Table {

    public enum Align { LEFT, CENTER, RIGHT }

    private final String[] headers;
    private final Align[] aligns;
    private final List<String[]> rows = new ArrayList<>();

    public Table(String... headers) {
        this(headers, Align.LEFT);
    }

    public Table(String[] headers, Align align) {
        this.headers = headers;
        this.aligns = new Align[headers.length];
        for (int i = 0; i < headers.length; i++) {
            aligns[i] = align;
        }
    }

    public Table align(int column, Align align) {
        if (column >= 0 && column < aligns.length) {
            aligns[column] = align;
        }
        return this;
    }

    public Table row(Object... cells) {
        String[] row = new String[headers.length];
        for (int i = 0; i < headers.length; i++) {
            row[i] = i < cells.length && cells[i] != null ? String.valueOf(cells[i]) : "";
        }
        rows.add(row);
        return this;
    }

    public boolean isEmpty() {
        return rows.isEmpty();
    }

    public void print() {
        int[] widths = new int[headers.length];
        for (int i = 0; i < headers.length; i++) {
            widths[i] = Style.plain(headers[i]).length();
        }
        for (String[] row : rows) {
            for (int i = 0; i < headers.length; i++) {
                widths[i] = Math.max(widths[i], Style.plain(row[i]).length());
            }
        }

        StringBuilder rule = new StringBuilder("  +");
        for (int width : widths) {
            rule.append("-".repeat(width + 2)).append("+");
        }

        System.out.println(rule);
        System.out.println("  | " + render(headers, widths, Align.CENTER, true) + " |");
        System.out.println(rule);
        for (String[] row : rows) {
            System.out.println("  | " + render(row, widths, null, false) + " |");
        }
        System.out.println(rule);
    }

    private String render(String[] cells, int[] widths, Align forced, boolean header) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < cells.length; i++) {
            String visible = Style.plain(cells[i]);
            int padding = widths[i] - visible.length();
            Align align = forced != null ? forced : aligns[i];
            String padded;
            switch (align) {
                case RIGHT:
                    padded = " ".repeat(padding) + cells[i];
                    break;
                case CENTER:
                    int left = padding / 2;
                    padded = " ".repeat(left) + cells[i] + " ".repeat(padding - left);
                    break;
                default:
                    padded = cells[i] + " ".repeat(padding);
            }
            if (i > 0) {
                out.append(" | ");
            }
            out.append(header ? Style.bold(padded) : padded);
        }
        return out.toString();
    }
}
