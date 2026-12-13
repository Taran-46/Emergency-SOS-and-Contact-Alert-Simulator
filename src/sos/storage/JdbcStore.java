package sos.storage;

import sos.model.AlertStatus;
import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional JDBC persistence: the same three tables, stored in a relational
 * database instead of CSV.
 *
 * <p>Uses an <b>embedded H2</b> database, so it runs with no server, no
 * installation and no password. The driver jar is {@code lib/h2.jar}. The
 * database file lives at {@code data/sosdb.mv.db}.
 *
 * <h2>What this class demonstrates</h2>
 * <ul>
 *   <li>{@code DriverManager.getConnection} with a JDBC URL</li>
 *   <li>{@code PreparedStatement} with {@code ?} parameter binding, which is
 *       also the defence against SQL injection: the values are sent separately
 *       from the statement text, so they can never be parsed as SQL</li>
 *   <li>{@code executeUpdate()} for INSERT / DELETE / CREATE</li>
 *   <li>{@code executeQuery()} plus a {@code ResultSet} cursor for SELECT</li>
 *   <li>typed getters ({@code getInt}, {@code getString}) and Java-object
 *       mapping</li>
 *   <li>a transaction: every save runs inside one, and rolls back on failure so
 *       the database is never left half-written</li>
 *   <li>resource management with try-with-resources on every statement</li>
 * </ul>
 *
 * <p>The application keeps CSV as its default so a demo can never fail on a
 * machine without the jar. {@code --jdbc} switches the persistence path here.
 */
public class JdbcStore {

    /** H2 in embedded mode, writing into the data directory. */
    public static final String DEFAULT_URL = "jdbc:h2:./data/sosdb";

    private final String url;
    private final String user;
    private final String password;

    public JdbcStore(String url) {
        this(url, "sa", "");
    }

    public JdbcStore(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    public String url() {
        return url;
    }

    /** True when the H2 driver is on the classpath. */
    public static boolean driverAvailable() {
        try {
            Class.forName("org.h2.Driver");
            return true;
        } catch (ClassNotFoundException missing) {
            return false;
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    /**
     * Creates the schema if it is not already there.
     *
     * <p>{@code IF NOT EXISTS} makes this safe to call on every start, which is
     * simpler than probing for the tables first.
     */
    public void initialise() throws SQLException {
        try (Connection connection = connect();
             Statement statement = connection.createStatement()) {

            statement.executeUpdate(
                    "CREATE TABLE IF NOT EXISTS contacts ("
                            + "  id VARCHAR(16) PRIMARY KEY,"
                            + "  name VARCHAR(80) NOT NULL,"
                            + "  phone VARCHAR(32),"
                            + "  email VARCHAR(120),"
                            + "  relationship VARCHAR(60),"
                            + "  priority INT NOT NULL,"
                            + "  active BOOLEAN NOT NULL)");

            statement.executeUpdate(
                    "CREATE TABLE IF NOT EXISTS alerts ("
                            + "  id VARCHAR(32) PRIMARY KEY,"
                            + "  severity VARCHAR(16) NOT NULL,"
                            + "  status VARCHAR(24) NOT NULL,"
                            + "  created_at TIMESTAMP,"
                            + "  acknowledged_at TIMESTAMP,"
                            + "  resolved_at TIMESTAMP,"
                            + "  location VARCHAR(200),"
                            + "  description VARCHAR(2000))");

            statement.executeUpdate(
                    "CREATE TABLE IF NOT EXISTS notifications ("
                            + "  id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                            + "  alert_id VARCHAR(32) NOT NULL,"
                            + "  contact_id VARCHAR(16),"
                            + "  contact_name VARCHAR(80),"
                            + "  channel VARCHAR(16) NOT NULL,"
                            + "  status VARCHAR(16) NOT NULL,"
                            + "  sent_at TIMESTAMP,"
                            + "  detail VARCHAR(300),"
                            + "  FOREIGN KEY (alert_id) REFERENCES alerts(id) ON DELETE CASCADE)");
        }
    }

    // ----------------------------------------------------------------- write

    /**
     * Replaces the stored contacts with {@code contacts}, in one transaction.
     *
     * <p>Delete-then-insert keeps the database an exact mirror of memory, which
     * is simpler to reason about than diffing. Doing it inside a transaction
     * means a failure part-way leaves the previous contents intact.
     */
    public void saveContacts(List<Contact> contacts) throws SQLException {
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try {
                try (Statement clear = connection.createStatement()) {
                    clear.executeUpdate("DELETE FROM contacts");
                }
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO contacts (id, name, phone, email, relationship, priority, active)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                    for (Contact c : contacts) {
                        insert.setString(1, c.getId());
                        insert.setString(2, c.getName());
                        insert.setString(3, c.getPhone());
                        insert.setString(4, c.getEmail());
                        insert.setString(5, c.getRelationship());
                        insert.setInt(6, c.getPriority());
                        insert.setBoolean(7, c.isActive());
                        insert.addBatch();
                    }
                    insert.executeBatch();
                }
                connection.commit();
            } catch (SQLException failure) {
                connection.rollback();
                throw failure;
            }
        }
    }

    /** Replaces the stored alerts and their notifications, in one transaction. */
    public void saveAlerts(List<SosAlert> alerts) throws SQLException {
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try {
                try (Statement clear = connection.createStatement()) {
                    // notifications first: the foreign key would block the other order
                    clear.executeUpdate("DELETE FROM notifications");
                    clear.executeUpdate("DELETE FROM alerts");
                }

                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO alerts (id, severity, status, created_at, acknowledged_at,"
                                + " resolved_at, location, description)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                    for (SosAlert a : alerts) {
                        insert.setString(1, a.getId());
                        insert.setString(2, a.getSeverity().getLabel());
                        insert.setString(3, a.getStatus().getLabel());
                        insert.setTimestamp(4, toTimestamp(a.getCreatedAt()));
                        insert.setTimestamp(5, toTimestamp(a.getAcknowledgedAt()));
                        insert.setTimestamp(6, toTimestamp(a.getResolvedAt()));
                        insert.setString(7, a.getLocation());
                        insert.setString(8, a.getDescription());
                        insert.addBatch();
                    }
                    insert.executeBatch();
                }

                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO notifications (alert_id, contact_id, contact_name, channel,"
                                + " status, sent_at, detail) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                    for (SosAlert a : alerts) {
                        for (Notification n : a.getNotifications()) {
                            insert.setString(1, a.getId());
                            insert.setString(2, n.getContactId());
                            insert.setString(3, n.getContactName());
                            insert.setString(4, n.getChannel());
                            insert.setString(5, n.getStatus().getLabel());
                            insert.setTimestamp(6, toTimestamp(n.getSentAt()));
                            insert.setString(7, n.getDetail());
                            insert.addBatch();
                        }
                    }
                    insert.executeBatch();
                }

                connection.commit();
            } catch (SQLException failure) {
                connection.rollback();
                throw failure;
            }
        }
    }

    // ------------------------------------------------------------------ read

    /** Reads contacts, ordered by priority then name. */
    public List<Contact> loadContacts() throws SQLException {
        List<Contact> contacts = new ArrayList<>();
        try (Connection connection = connect();
             PreparedStatement select = connection.prepareStatement(
                     "SELECT id, name, phone, email, relationship, priority, active"
                             + " FROM contacts ORDER BY priority, name");
             ResultSet rows = select.executeQuery()) {

            while (rows.next()) {
                contacts.add(new Contact(
                        rows.getString("id"),
                        rows.getString("name"),
                        rows.getString("phone"),
                        rows.getString("email"),
                        rows.getString("relationship"),
                        rows.getInt("priority"),
                        rows.getBoolean("active")));
            }
        }
        return contacts;
    }

    /** Reads alerts with their notifications attached, newest first. */
    public List<SosAlert> loadAlerts() throws SQLException {
        List<SosAlert> alerts = new ArrayList<>();
        try (Connection connection = connect()) {
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT id, severity, status, created_at, acknowledged_at, resolved_at,"
                            + " location, description FROM alerts ORDER BY created_at DESC");
                 ResultSet rows = select.executeQuery()) {

                while (rows.next()) {
                    alerts.add(SosAlert.restored(
                            rows.getString("id"),
                            parseSeverity(rows.getString("severity")),
                            parseStatus(rows.getString("status")),
                            toLocalDateTime(rows.getTimestamp("created_at")),
                            toLocalDateTime(rows.getTimestamp("acknowledged_at")),
                            toLocalDateTime(rows.getTimestamp("resolved_at")),
                            rows.getString("location"),
                            rows.getString("description")));
                }
            }

            // one query for all notifications, then attach by alert id
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT alert_id, contact_id, contact_name, channel, status, sent_at, detail"
                            + " FROM notifications ORDER BY id");
                 ResultSet rows = select.executeQuery()) {

                while (rows.next()) {
                    String alertId = rows.getString("alert_id");
                    Notification n = new Notification(
                            rows.getString("contact_id"),
                            rows.getString("contact_name"),
                            rows.getString("channel"),
                            parseNotificationStatus(rows.getString("status")),
                            toLocalDateTime(rows.getTimestamp("sent_at")),
                            rows.getString("detail"));
                    for (SosAlert alert : alerts) {
                        if (alert.getId().equals(alertId)) {
                            alert.addNotification(n);
                            break;
                        }
                    }
                }
            }
        }
        return alerts;
    }

    /** Row counts per table, for the dashboard and for tests. */
    public int[] rowCounts() throws SQLException {
        int[] counts = new int[3];
        String[] tables = {"contacts", "alerts", "notifications"};
        try (Connection connection = connect()) {
            for (int i = 0; i < tables.length; i++) {
                try (PreparedStatement select = connection.prepareStatement(
                        "SELECT COUNT(*) FROM " + tables[i]);
                     ResultSet rows = select.executeQuery()) {
                    rows.next();
                    counts[i] = rows.getInt(1);
                }
            }
        }
        return counts;
    }

    /** Deletes every row, keeping the schema. */
    public void clear() throws SQLException {
        try (Connection connection = connect();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM notifications");
            statement.executeUpdate("DELETE FROM alerts");
            statement.executeUpdate("DELETE FROM contacts");
        }
    }

    // ----------------------------------------------------------------- casting

    private static java.sql.Timestamp toTimestamp(LocalDateTime value) {
        return value == null ? null : java.sql.Timestamp.valueOf(value);
    }

    private static LocalDateTime toLocalDateTime(java.sql.Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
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
}
