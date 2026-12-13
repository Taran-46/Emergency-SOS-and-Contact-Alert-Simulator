package sos.storage;

import sos.model.AlertStatus;
import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.StreamTokenizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Plain-text alert log written with the classic {@code java.io} character
 * streams, and read back with a {@link StreamTokenizer}.
 *
 * <p>{@code DataStore} already persists CSV through {@code java.nio.file},
 * which is the right tool for the application's own storage. This class exists
 * for a different job: producing a human-readable export a person can open in
 * Notepad, and showing the {@code java.io} API doing real work.
 *
 * <h2>The format</h2>
 * One record per line, fields separated by {@code '|'}, each field written as
 * {@code key=value}:
 *
 * <pre>
 *   # Emergency SOS alert log
 *   ALERT|id=SOS-20261124-001|severity=Critical|status=Open|created=2026-11-24T19:40|location=Sector 14|description=Chest pain
 *   NOTIFY|channel=CALL|contact=Aarav Sharma|status=Delivered|detail=connected in 2s
 * </pre>
 *
 * <p>The separator is {@code '|'} rather than a space precisely so that values
 * may contain spaces. A whitespace-separated format cannot round-trip
 * {@code location=Sector 14}, because the reader has no way to tell whether the
 * space ends the value or belongs inside it.
 *
 * <h2>Why a StreamTokenizer on the reading side</h2>
 * {@code StreamTokenizer} splits a stream into words while tracking line
 * numbers, and honours a comment character for free, which suits a log far
 * better than a hand-written {@code split(",")} does. It is configured so that:
 * <ul>
 *   <li>{@code ' '} (32) through {@code 'ÿ'} (255) are word characters, so a
 *       space inside a value is part of the word rather than a delimiter;</li>
 *   <li>control characters 0-31 are whitespace, which keeps newline handling
 *       and {@code eolIsSignificant(true)} working;</li>
 *   <li>{@code '|'} is an ordinary character, so it terminates a word and
 *       becomes its own one-character token, which the parser discards;</li>
 *   <li>{@code '#'} starts a comment, so a log may be annotated by hand without
 *       breaking the import.</li>
 * </ul>
 */
public final class TextExporter {

    private static final char SEPARATOR = '|';
    private static final String ALERT = "ALERT";
    private static final String NOTIFY = "NOTIFY";

    private TextExporter() {
    }

    // ----------------------------------------------------------------- write

    /**
     * Writes every alert and its notifications to {@code file}.
     *
     * <p>Uses {@code try-with-resources} so the writer is closed on every path,
     * including an exception mid-write. The parent directory is created first so
     * the call works on a fresh checkout.
     */
    public static void export(List<SosAlert> alerts, File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("could not create directory: " + parent);
        }

        int alertCount = 0;
        int notifyCount = 0;

        try (BufferedWriter writer = new BufferedWriter(new FileWriter(file))) {
            writer.write("# Emergency SOS alert log - plain text export");
            writer.newLine();
            writer.write("# generated " + LocalDateTime.now());
            writer.newLine();

            for (SosAlert alert : alerts) {
                writer.write(ALERT
                        + SEPARATOR + "id=" + flat(alert.getId())
                        + SEPARATOR + "severity=" + flat(alert.getSeverity().getLabel())
                        + SEPARATOR + "status=" + flat(alert.getStatus().getLabel())
                        + SEPARATOR + "created=" + flat(String.valueOf(alert.getCreatedAt()))
                        + SEPARATOR + "location=" + flat(alert.getLocation())
                        + SEPARATOR + "description=" + flat(alert.getDescription()));
                writer.newLine();
                alertCount++;

                for (Notification n : alert.getNotifications()) {
                    writer.write(NOTIFY
                            + SEPARATOR + "channel=" + flat(n.getChannel())
                            + SEPARATOR + "contact=" + flat(n.getContactName())
                            + SEPARATOR + "status=" + flat(n.getStatus().getLabel())
                            + SEPARATOR + "detail=" + flat(n.getDetail()));
                    writer.newLine();
                    notifyCount++;
                }
                writer.newLine();
            }
        }
        System.out.println("Exported " + alertCount + " alert(s) and "
                + notifyCount + " notification(s) to " + file.getPath());
    }

    /**
     * Collapses newlines and removes the field separator, so one record never
     * spans two lines and never gains a field.
     */
    private static String flat(String value) {
        if (value == null) {
            return "-";
        }
        String flat = value.replace('\r', ' ')
                .replace('\n', ' ')
                .replace(SEPARATOR, '/')
                .trim();
        return flat.isEmpty() ? "-" : flat;
    }

    // ------------------------------------------------------------------ read

    /**
     * Reads back a file produced by {@link #export}.
     *
     * <p>Rebuilds each alert and re-attaches its notifications, mirroring what
     * {@code DataStore.loadAlertsWithNotifications()} does for CSV. Notifications
     * are gathered into a map keyed by alert id first and applied second, because
     * an alert's notifications are written on the lines that follow it.
     */
    public static List<SosAlert> read(File file) throws IOException {
        Map<String, List<Notification>> byAlert = new LinkedHashMap<>();
        List<SosAlert> root = new ArrayList<>();

        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            StreamTokenizer tokenizer = new StreamTokenizer(reader);
            tokenizer.resetSyntax();
            tokenizer.wordChars(32, 255);      // space .. ÿ, spaces belong to words
            tokenizer.whitespaceChars(0, 31);  // controls, including newline
            tokenizer.ordinaryChar(SEPARATOR); // '|' ends a word and stands alone
            tokenizer.commentChar('#');        // hand annotations are ignored
            tokenizer.eolIsSignificant(true);  // records are line-oriented
            tokenizer.slashSlashComments(false);
            tokenizer.slashStarComments(false);

            List<String> line = new ArrayList<>();
            int token = tokenizer.nextToken();
            while (token != StreamTokenizer.TT_EOF) {
                if (token == StreamTokenizer.TT_EOL) {
                    if (!line.isEmpty()) {
                        applyLine(line, root, byAlert);
                        line.clear();
                    }
                } else if (token != SEPARATOR) {
                    line.add(tokenizer.sval == null ? String.valueOf(tokenizer.nval) : tokenizer.sval);
                }
                token = tokenizer.nextToken();
            }
            // a final line without a trailing newline still counts
            if (!line.isEmpty()) {
                applyLine(line, root, byAlert);
            }
        }

        for (SosAlert alert : root) {
            List<Notification> stored = byAlert.get(alert.getId());
            if (stored != null) {
                for (Notification n : stored) {
                    alert.addNotification(n);
                }
            }
        }
        return root;
    }

    /** Parses one tokenised line: {@code HEADER|key=value|key=value|...}. */
    private static void applyLine(List<String> tokens, List<SosAlert> root,
                                  Map<String, List<Notification>> byAlert) {
        String header = tokens.get(0);
        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 1; i < tokens.size(); i++) {
            String token = tokens.get(i);
            int equals = token.indexOf('=');
            if (equals > 0) {
                fields.put(token.substring(0, equals), token.substring(equals + 1));
            }
        }

        if (ALERT.equals(header)) {
            SosAlert alert = SosAlert.restored(
                    value(fields, "id", "UNKNOWN"),
                    parseSeverity(value(fields, "severity", "Low")),
                    parseStatus(value(fields, "status", "Open")),
                    parseDate(value(fields, "created", "")),
                    null,
                    null,
                    value(fields, "location", "Unknown location"),
                    value(fields, "description", ""));
            root.add(alert);
            byAlert.computeIfAbsent(alert.getId(), key -> new ArrayList<>());
        } else if (NOTIFY.equals(header) && !root.isEmpty()) {
            SosAlert last = root.get(root.size() - 1);
            Notification n = new Notification(
                    last.getId(),
                    value(fields, "contact", "Unknown"),
                    value(fields, "channel", "SMS"),
                    parseNotificationStatus(value(fields, "status", "Delivered")),
                    last.getCreatedAt(),
                    value(fields, "detail", ""));
            byAlert.computeIfAbsent(last.getId(), key -> new ArrayList<>()).add(n);
        }
    }

    private static String value(Map<String, String> fields, String key, String fallback) {
        String found = fields.get(key);
        return found == null || found.isEmpty() || "-".equals(found) ? fallback : found;
    }

    private static Severity parseSeverity(String text) {
        try {
            return Severity.fromLabel(text);
        } catch (IllegalArgumentException unknown) {
            return Severity.LOW;
        }
    }

    private static AlertStatus parseStatus(String text) {
        try {
            return AlertStatus.fromLabel(text);
        } catch (IllegalArgumentException unknown) {
            return AlertStatus.OPEN;
        }
    }

    private static Notification.Status parseNotificationStatus(String text) {
        try {
            return Notification.Status.fromLabel(text);
        } catch (IllegalArgumentException unknown) {
            return Notification.Status.DELIVERED;
        }
    }

    private static LocalDateTime parseDate(String text) {
        if (text == null || text.isBlank() || "-".equals(text)) {
            return LocalDateTime.now();
        }
        try {
            return LocalDateTime.parse(text.trim());
        } catch (RuntimeException unreadable) {
            return LocalDateTime.now();
        }
    }
}
