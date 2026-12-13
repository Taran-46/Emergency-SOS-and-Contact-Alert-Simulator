package sos.storage;

import sos.model.Contact;
import sos.model.SosAlert;

import java.io.IOException;
import java.util.List;

/**
 * The persistence seam: everything the services need from storage, and nothing
 * more.
 *
 * <p>Two implementations satisfy it. {@link DataStore} writes CSV files and is
 * the default; {@link JdbcBackedStore} writes to the embedded H2 database and is
 * selected by {@code --jdbc}. The services hold this interface rather than
 * {@code DataStore}, so the backend becomes a construction-time decision and
 * neither the console nor the dashboard knows which one is in use.
 *
 * <p>One deliberate choice: the methods declare {@link IOException}, not
 * {@link java.sql.SQLException}. The services were written against file storage
 * and their callers already handle {@code IOException}; making the interface
 * match keeps that contract intact and lets the JDBC implementation translate
 * its own exception types at the boundary, where the translation belongs.
 */
public interface Store {

    /** Every stored contact, in no particular order. */
    List<Contact> loadContacts() throws IOException;

    /** Replaces the stored contacts with this list. */
    void saveContacts(List<Contact> contacts) throws IOException;

    /** Every stored alert, with its recorded notifications already attached. */
    List<SosAlert> loadAlertsWithNotifications() throws IOException;

    /** Replaces the stored alerts, and their notifications, with this list. */
    void saveAlerts(List<SosAlert> alerts) throws IOException;
}
