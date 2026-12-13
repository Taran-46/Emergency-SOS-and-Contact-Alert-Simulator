package sos.storage;

import sos.model.Contact;
import sos.model.SosAlert;

import java.io.IOException;
import java.sql.SQLException;
import java.util.List;

/**
 * Presents {@link JdbcStore} as a {@link Store}.
 *
 * <p>This is an adapter, and it exists for one reason: {@code JdbcStore} reports
 * failures as {@link SQLException}, while the services were written against
 * file storage and expect {@link IOException}. Rather than weaken one side or
 * push SQL types up into the service layer, the translation happens here, at the
 * single boundary where the two worlds meet.
 *
 * <p>{@code JdbcStore} keeps its own signatures, so the tests and the
 * {@code --advanced} walkthrough can still assert on raw {@code SQLException}
 * behaviour — transaction rollback and parameter binding — without this class in
 * the way.
 */
public final class JdbcBackedStore implements Store {

    private final JdbcStore database;

    public JdbcBackedStore(JdbcStore database) {
        this.database = database;
    }

    /** The wrapped store, for the few callers that need the SQL details. */
    public JdbcStore database() {
        return database;
    }

    @Override
    public List<Contact> loadContacts() throws IOException {
        try {
            return database.loadContacts();
        } catch (SQLException failure) {
            throw new IOException("Could not read contacts from the database: "
                    + failure.getMessage(), failure);
        }
    }

    @Override
    public void saveContacts(List<Contact> contacts) throws IOException {
        try {
            database.saveContacts(contacts);
        } catch (SQLException failure) {
            throw new IOException("Could not save contacts to the database: "
                    + failure.getMessage(), failure);
        }
    }

    @Override
    public List<SosAlert> loadAlertsWithNotifications() throws IOException {
        try {
            // JdbcStore.loadAlerts() already attaches the notifications.
            return database.loadAlerts();
        } catch (SQLException failure) {
            throw new IOException("Could not read alerts from the database: "
                    + failure.getMessage(), failure);
        }
    }

    @Override
    public void saveAlerts(List<SosAlert> alerts) throws IOException {
        try {
            database.saveAlerts(alerts);
        } catch (SQLException failure) {
            throw new IOException("Could not save alerts to the database: "
                    + failure.getMessage(), failure);
        }
    }
}
