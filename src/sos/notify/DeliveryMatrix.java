package sos.notify;

import sos.model.Notification;
import sos.model.Severity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A two-dimensional tally of delivery attempts: one row per severity, one
 * column per channel.
 *
 * This is the multi-dimensional array used by the dashboard. A grid is the
 * natural shape here because the two axes are fixed and small (4 severities by
 * 3 channels), and it is printed directly as a table.
 */
public class DeliveryMatrix {

    private final int[][] attempts;
    private final int[][] delivered;
    private final Severity[] rows;
    private final List<String> columns;

    public DeliveryMatrix() {
        this.rows = orderedSeverities();
        this.columns = new ArrayList<>(Channels.ALL);
        this.attempts = new int[rows.length][columns.size()];
        this.delivered = new int[rows.length][columns.size()];
    }

    /** Rows run most urgent first, matching the rest of the dashboard. */
    private static Severity[] orderedSeverities() {
        Severity[] all = Severity.values();
        Severity[] ordered = new Severity[all.length];
        for (int i = 0; i < all.length; i++) {
            ordered[i] = all[all.length - 1 - i];
        }
        return ordered;
    }

    /** Counts one notification into the right cell. */
    public void record(Severity severity, String channel, boolean wasDelivered) {
        int row = rowOf(severity);
        int col = Channels.indexOf(channel);
        if (row < 0 || col < 0) {
            return;
        }
        attempts[row][col]++;
        if (wasDelivered) {
            delivered[row][col]++;
        }
    }

    public void recordAll(Severity severity, List<Notification> notifications) {
        for (Notification n : notifications) {
            record(severity, n.getChannel(), n.isDelivered());
        }
    }

    private int rowOf(Severity severity) {
        for (int i = 0; i < rows.length; i++) {
            if (rows[i] == severity) {
                return i;
            }
        }
        return -1;
    }

    public int attemptCount(int row, int col) {
        return attempts[row][col];
    }

    public int deliveredCount(int row, int col) {
        return delivered[row][col];
    }

    public int rowTotal(int row) {
        int total = 0;
        for (int col = 0; col < columns.size(); col++) {
            total += attempts[row][col];
        }
        return total;
    }

    public int columnTotal(int col) {
        int total = 0;
        for (int row = 0; row < rows.length; row++) {
            total += attempts[row][col];
        }
        return total;
    }

    public int grandTotal() {
        int total = 0;
        for (int row = 0; row < rows.length; row++) {
            total += rowTotal(row);
        }
        return total;
    }

    public Severity severityAt(int row) {
        return rows[row];
    }

    public String channelAt(int col) {
        return columns.get(col);
    }

    public int rowCount() {
        return rows.length;
    }

    public int columnCount() {
        return columns.size();
    }

    /** Delivery success rate for one cell, as a percentage. */
    public double successRate(int row, int col) {
        int tries = attempts[row][col];
        if (tries == 0) {
            return 0;
        }
        return (delivered[row][col] * 100.0) / tries;
    }

    /** Channel totals as a plain map, in the same order as the matrix columns. */
    public Map<String, Long> channelTotals() {
        Map<String, Long> totals = new java.util.LinkedHashMap<>();
        for (int col = 0; col < columns.size(); col++) {
            long sum = 0;
            for (int row = 0; row < rows.length; row++) {
                sum += attempts[row][col];
            }
            totals.put(columns.get(col), Long.valueOf(sum));
        }
        return totals;
    }
}
