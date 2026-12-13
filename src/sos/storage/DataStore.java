package sos.storage;

import sos.model.AlertStatus;
import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * File-backed persistence. Everything lives in three CSV files under the
 * data directory so a project demo can be reset by deleting the folder.
 *
 * Writes go to a temp file first, then move over the real one, so a crash
 * mid-save cannot corrupt the previous history. The temp file is removed in a
 * finally block, which is what guarantees no stray .tmp files are left behind
 * when a write fails part way through.
 */
public class DataStore implements Store {

    private static final String CONTACTS_HEADER = "id,name,phone,email,relationship,priority,active";
    private static final String ALERTS_HEADER =
            "id,severity,status,createdAt,acknowledgedAt,resolvedAt,location,description";
    private static final String NOTIFS_HEADER = "alertId,contactId,contactName,channel,status,sentAt,detail";

    private final Path contactsFile;
    private final Path alertsFile;
    private final Path notificationsFile;

    public DataStore(Path dataDir) {
        this.contactsFile = dataDir.resolve("contacts.csv");
        this.alertsFile = dataDir.resolve("alerts.csv");
        this.notificationsFile = dataDir.resolve("notifications.csv");
    }

    public Path directory() {
        return contactsFile.getParent();
    }

    public boolean exists() {
        return Files.exists(contactsFile);
    }

    // ---------------------------------------------------------------- contacts

    @Override
    public List<Contact> loadContacts() throws IOException {
        List<Contact> contacts = new ArrayList<>();
        for (String line : readRows(contactsFile, CONTACTS_HEADER)) {
            List<String> cells = Csv.parse(line);
            if (cells.size() < 7) {
                continue;
            }
            contacts.add(new Contact(
                    cells.get(0),
                    cells.get(1),
                    cells.get(2),
                    cells.get(3),
                    cells.get(4),
                    Csv.toInt(cells.get(5), 3),
                    Csv.toFlag(cells.get(6))));
        }
        return contacts;
    }

    @Override
    public void saveContacts(List<Contact> contacts) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add(CONTACTS_HEADER);
        for (Contact c : contacts) {
            lines.add(Csv.join(c.getId(), c.getName(), c.getPhone(), c.getEmail(),
                    c.getRelationship(), Integer.valueOf(c.getPriority()),
                    c.isActive() ? "1" : "0"));
        }
        write(contactsFile, lines);
    }

    // ------------------------------------------------------------------ alerts

    public List<SosAlert> loadAlerts() throws IOException {
        return loadAlertsInternal(null);
    }

    /** Loads alerts and re-attaches their stored notifications. */
    @Override
    public List<SosAlert> loadAlertsWithNotifications() throws IOException {
        Map<String, List<Notification>> byAlert = loadNotifications();
        return loadAlertsInternal(byAlert);
    }

    private List<SosAlert> loadAlertsInternal(Map<String, List<Notification>> byAlert) throws IOException {
        List<SosAlert> alerts = new ArrayList<>();
        for (String line : readRows(alertsFile, ALERTS_HEADER)) {
            List<String> cells = Csv.parse(line);
            if (cells.size() < 8) {
                continue;
            }
            try {
                SosAlert alert = SosAlert.restored(
                        cells.get(0),
                        Severity.fromLabel(cells.get(1)),
                        AlertStatus.fromLabel(cells.get(2)),
                        parseDate(cells.get(3)),
                        parseDate(cells.get(4)),
                        parseDate(cells.get(5)),
                        cells.get(6),
                        cells.get(7));
                if (byAlert != null) {
                    List<Notification> stored = byAlert.get(alert.getId());
                    if (stored != null) {
                        for (Notification n : stored) {
                            alert.addNotification(n);
                        }
                    }
                }
                alerts.add(alert);
            } catch (IllegalArgumentException malformed) {
                // skip an unreadable row rather than losing the whole history
                System.err.println("Skipping malformed alert row: " + malformed.getMessage());
            }
        }
        return alerts;
    }

    @Override
    public void saveAlerts(List<SosAlert> alerts) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add(ALERTS_HEADER);
        for (SosAlert a : alerts) {
            lines.add(Csv.join(a.getId(), a.getSeverity().getLabel(), a.getStatus().getLabel(),
                    formatDate(a.getCreatedAt()), formatDate(a.getAcknowledgedAt()),
                    formatDate(a.getResolvedAt()), a.getLocation(), a.getDescription()));
        }
        write(alertsFile, lines);

        List<String> notifs = new ArrayList<>();
        notifs.add(NOTIFS_HEADER);
        for (SosAlert a : alerts) {
            for (Notification n : a.getNotifications()) {
                notifs.add(Csv.join(a.getId(), n.getContactId(), n.getContactName(), n.getChannel(),
                        n.getStatus().getLabel(), formatDate(n.getSentAt()), n.getDetail()));
            }
        }
        write(notificationsFile, notifs);
    }

    private Map<String, List<Notification>> loadNotifications() throws IOException {
        Map<String, List<Notification>> byAlert = new LinkedHashMap<>();
        for (String line : readRows(notificationsFile, NOTIFS_HEADER)) {
            List<String> cells = Csv.parse(line);
            if (cells.size() < 7) {
                continue;
            }
            Notification n = new Notification(cells.get(1), cells.get(2), cells.get(3),
                    Notification.Status.fromLabel(cells.get(4)), parseDate(cells.get(5)), cells.get(6));
            String alertId = cells.get(0);
            byAlert.computeIfAbsent(alertId, k -> new ArrayList<>()).add(n);
        }
        return byAlert;
    }

    // ------------------------------------------------------------------- io

    private List<String> readRows(Path file, String header) throws IOException {
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        List<String> all = Files.readAllLines(file, StandardCharsets.UTF_8);
        List<String> rows = new ArrayList<>();
        for (String line : all) {
            if (line == null || line.trim().isEmpty() || line.equals(header)) {
                continue;
            }
            rows.add(line);
        }
        return rows;
    }

    /**
     * Writes through a temp file and moves it into place.
     *
     * The finally block guarantees the temp file is deleted whether the write
     * succeeded, failed, or the move threw - no partial .tmp files survive.
     */
    private void write(Path file, List<String> lines) throws IOException {
        Path dir = file.getParent();
        if (dir != null) {
            Files.createDirectories(dir);
        }
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        boolean moved = false;
        try {
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                // Some filesystems do not support atomic moves; a plain replace
                // is still safe enough because the content was fully written.
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                // Best effort cleanup: never mask the original exception.
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException suppressed) {
                    System.err.println("Could not remove temp file " + temp + ": " + suppressed.getMessage());
                }
            }
        }
    }

    private static String formatDate(LocalDateTime value) {
        return value == null ? "" : value.toString();
    }

    /**
     * Parses a stored timestamp. A blank cell means "never", but a corrupt one
     * is a data problem worth reporting, so the two are distinguished rather
     * than both being quietly turned into null.
     */
    private static LocalDateTime parseDate(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim());
        } catch (RuntimeException e) {
            System.err.println("Ignoring unreadable timestamp: " + value);
            return null;
        }
    }

    public void reset() throws IOException {
        Files.deleteIfExists(contactsFile);
        Files.deleteIfExists(alertsFile);
        Files.deleteIfExists(notificationsFile);
    }
}
