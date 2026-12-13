package sos;

import sos.exception.InvalidContactException;
import sos.model.Contact;
import sos.model.SosAlert;
import sos.notify.DeliveryLog;
import sos.notify.NotificationEngine;
import sos.notify.OverdueWatcher;
import sos.service.AlertService;
import sos.service.ContactService;
import sos.storage.DataStore;
import sos.storage.JdbcStore;
import sos.ui.Menu;
import sos.ui.Renderer;
import sos.util.Console;
import sos.util.Style;
import sos.web.WebServer;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Entry point.
 *
 *   java -cp out sos.Main              interactive console
 *   java -cp out sos.Main --demo       scripted walkthrough, then exit
 *   java -cp out sos.Main --advanced   JDBC, producer-consumer, streams, paging
 *   java -cp out sos.Main --race       concurrency demonstration (race + fix)
 *   java -cp out sos.Main --web        browser dashboard on http://127.0.0.1:8080
 *   java -cp out sos.Main --jdbc       persist to the H2 database instead of CSV
 *   java -cp out sos.Main --reset      wipe saved data first
 *   java -cp out sos.Main --no-color   disable ANSI colour
 */
public class Main {

    public static void main(String[] args) {
        boolean demo = false;
        boolean reset = false;
        boolean race = false;
        boolean advanced = false;
        boolean jdbc = false;
        boolean web = false;
        int webPort = 8080;

        for (int i = 0; i < args.length; i++) {
            switch (args[i].toLowerCase()) {
                case "--demo":
                    demo = true;
                    break;
                case "--advanced":
                    advanced = true;
                    break;
                case "--race":
                    race = true;
                    break;
                case "--jdbc":
                    jdbc = true;
                    break;
                case "--web":
                    web = true;
                    break;
                case "--port":
                    if (i + 1 >= args.length) {
                        System.out.println("--port needs a number, for example --port 9000");
                        return;
                    }
                    try {
                        webPort = Integer.parseInt(args[++i]);
                    } catch (NumberFormatException notANumber) {
                        System.out.println("--port needs a number, for example --port 9000");
                        return;
                    }
                    break;
                case "--reset":
                    reset = true;
                    break;
                case "--no-color":
                    System.setProperty("sos.color", "false");
                    break;
                default:
                    System.out.println("Unknown option: " + args[i]);
                    System.out.println("Usage: java -cp out sos.Main "
                            + "[--demo] [--advanced] [--race] [--web [--port N]] "
                            + "[--jdbc] [--reset] [--no-color]");
                    return;
            }
        }

        if (race) {
            RaceDemo.run();
            return;
        }

        Path dataDir = Paths.get("data");
        DataStore store = new DataStore(dataDir);
        // the scripted demo always starts from a clean slate so it is repeatable
        if (reset || demo) {
            try {
                store.reset();
                System.out.println("Saved data cleared.");
            } catch (IOException e) {
                System.out.println("Could not reset data: " + e.getMessage());
            }
        }

        ContactService contacts = new ContactService(store);
        NotificationEngine engine = new NotificationEngine();
        AlertService alerts = new AlertService(store, contacts, engine);
        Renderer out = new Renderer();

        try {
            if (jdbc) {
                loadFromDatabase(store, contacts, alerts, out);
            } else if (store.exists()) {
                contacts.load();
                alerts.load();
            } else {
                contacts.seedDefaults();
                contacts.save();
                alerts.save();
            }
        } catch (IOException e) {
            System.out.println(Style.red("Could not load saved data: " + e.getMessage()));
            System.out.println("Starting with a fresh in-memory session.");
        } catch (InvalidContactException e) {
            // Seed data is compiled in, so this means the seed block is broken.
            System.out.println(Style.red("Seed contacts are invalid: " + e.getMessage()));
            return;
        }

        Runnable saveHook = new Runnable() {
            @Override
            public void run() {
                try {
                    alerts.save();
                } catch (IOException e) {
                    throw new IllegalStateException(e.getMessage(), e);
                }
            }
        };

        if (demo) {
            Demo.run(contacts, alerts, out, store);
            return;
        }

        if (advanced) {
            AdvancedDemo.run(contacts, alerts, out, store);
            return;
        }

        if (web) {
            runDashboard(contacts, alerts, webPort);
            return;
        }

        startOverdueWatcher(alerts, out);
        new Menu(new Console(), out, contacts, alerts, saveHook).run();
    }

    /**
     * Starts the browser dashboard and blocks until the process is stopped.
     *
     * <p>The console watcher is deliberately not started here: the dashboard
     * derives "overdue" from each alert's own window, so a second thread reading
     * the service lists would add a race without adding a feature.
     */
    private static void runDashboard(ContactService contacts, AlertService alerts, int preferredPort) {
        Path webRoot = Paths.get("web");
        if (!Files.isDirectory(webRoot)) {
            System.out.println(Style.yellow("The web/ folder is missing next to this program."));
            System.out.println("Expected: " + webRoot.toAbsolutePath());
            return;
        }

        WebServer server = new WebServer(contacts, alerts, webRoot);
        try {
            int port = server.start(preferredPort);
            Runtime.getRuntime().addShutdownHook(new Thread(server::close, "web-shutdown"));

            String url = "http://127.0.0.1:" + port + "/";
            System.out.println();
            System.out.println(Style.green("Dashboard running at " + url));
            System.out.println("Press Ctrl+C to stop the server.");
            openBrowser(url);
            server.await();
        } catch (IOException failure) {
            System.out.println(Style.red("Could not start the web server: " + failure.getMessage()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            server.close();
        }
    }

    /** Best effort: a headless machine still gets the printed URL. */
    private static void openBrowser(String url) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
            }
        } catch (Exception ignored) {
            // no desktop, no problem - the URL above is enough
        }
    }

    /**
     * Loads contacts and alerts from the embedded H2 database.
     *
     * <p>The database is the source of truth when it already holds data. When it
     * is empty, the CSV files are imported into it first (or the built-in seed
     * contacts are used if there is nothing on disk), so the first
     * {@code --jdbc} run never starts from an empty simulator.
     *
     * <p>Deliberately thorough about failure: if the driver jar is missing, the
     * database is locked, or the files cannot be written, the method falls back
     * to the CSV path rather than aborting. A persistence problem must never
     * stop the simulator from starting.
     */
    private static void loadFromDatabase(DataStore store, ContactService contacts,
                                         AlertService alerts, Renderer out)
            throws IOException, InvalidContactException {

        if (!JdbcStore.driverAvailable()) {
            System.out.println(Style.yellow("H2 driver not found on the classpath."));
            System.out.println("Run through run.bat (which adds lib\\h2.jar), or continue with CSV.");
            loadFromCsv(store, contacts, alerts);
            return;
        }

        JdbcStore db = new JdbcStore(JdbcStore.DEFAULT_URL);
        try {
            db.initialise();

            List<Contact> storedContacts = db.loadContacts();
            List<SosAlert> storedAlerts = db.loadAlerts();

            if (storedContacts.isEmpty() && storedAlerts.isEmpty()) {
                // First --jdbc run: adopt whatever the CSV layer already has.
                if (store.exists()) {
                    contacts.load();
                    alerts.load();
                } else {
                    contacts.seedDefaults();
                }
                db.saveContacts(contacts.all());
                db.saveAlerts(alerts.all());
                out.info("Database was empty - imported " + contacts.all().size()
                        + " contact(s) and " + alerts.all().size() + " alert(s) from CSV.");
                contacts.save();
                alerts.save();
                return;
            }

            // The database wins, and the CSV files are kept in step with it so
            // switching back to the default storage shows the same records.
            store.saveContacts(storedContacts);
            store.saveAlerts(storedAlerts);
            contacts.load();
            alerts.load();
            out.info("Loaded " + storedContacts.size() + " contact(s) and "
                    + storedAlerts.size() + " alert(s) from the database.");

        } catch (java.sql.SQLException failure) {
            System.out.println(Style.yellow("Database unavailable: " + failure.getMessage()));
            System.out.println("Falling back to CSV storage.");
            loadFromCsv(store, contacts, alerts);
        }
    }

    /** The default CSV path: load what is there, or seed the built-in contacts. */
    private static void loadFromCsv(DataStore store, ContactService contacts, AlertService alerts)
            throws IOException, InvalidContactException {
        if (store.exists()) {
            contacts.load();
            alerts.load();
        } else {
            contacts.seedDefaults();
            contacts.save();
            alerts.save();
        }
    }

    /**
     * Starts the daemon watcher that flags alerts going past their response
     * window. Daemon, so it never keeps the JVM alive after the menu exits.
     */
    private static void startOverdueWatcher(AlertService alerts, Renderer out) {
        OverdueWatcher watcher = new OverdueWatcher(new OverdueWatcher.AlertSource() {
            @Override
            public java.util.List<sos.model.SosAlert> snapshot() {
                return alerts.all();
            }
        }, 20000L);

        Thread thread = new Thread(watcher, "overdue-watcher");
        thread.setDaemon(true);
        thread.start();
    }
}
