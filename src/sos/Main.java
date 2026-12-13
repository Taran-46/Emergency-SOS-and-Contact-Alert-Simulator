package sos;

import sos.exception.InvalidContactException;
import sos.notify.DeliveryLog;
import sos.notify.NotificationEngine;
import sos.notify.OverdueWatcher;
import sos.service.AlertService;
import sos.service.ContactService;
import sos.storage.DataStore;
import sos.storage.JdbcBackedStore;
import sos.storage.JdbcStore;
import sos.storage.Store;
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
        DataStore csv = new DataStore(dataDir);
        // the scripted demo always starts from a clean slate so it is repeatable
        if (reset || demo) {
            try {
                csv.reset();
                System.out.println("Saved data cleared.");
            } catch (IOException e) {
                System.out.println("Could not reset data: " + e.getMessage());
            }
        }

        Renderer out = new Renderer();

        // The store has to be chosen before the services are built, because the
        // services hold it for their whole life. Reading the database here also
        // proves it is reachable before we commit to it.
        JdbcStore db = jdbc ? openDatabase(out) : null;
        boolean databaseEmpty = false;
        if (db != null) {
            try {
                databaseEmpty = db.loadContacts().isEmpty() && db.loadAlerts().isEmpty();
            } catch (java.sql.SQLException failure) {
                out.warn("Could not read the database: " + failure.getMessage());
                out.note("Falling back to CSV storage.");
                db = null;
            }
        }

        // Default is CSV; --jdbc swaps in the database. Nothing downstream -
        // neither the console nor the dashboard - can tell the difference.
        Store store = db == null ? csv : new JdbcBackedStore(db);

        ContactService contacts = new ContactService(store);
        NotificationEngine engine = new NotificationEngine();
        AlertService alerts = new AlertService(store, contacts, engine);

        try {
            if (db != null) {
                loadFromDatabase(db, csv, contacts, alerts, out, databaseEmpty);
            } else if (csv.exists()) {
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
            Demo.run(contacts, alerts, out, csv);
            return;
        }

        if (advanced) {
            AdvancedDemo.run(contacts, alerts, out, csv);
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
            System.out.println(Style.green("Operator dashboard  " + url));
            System.out.println(Style.green("Patient view        " + url + "sos.html"));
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
     * Opens the embedded database, or returns {@code null} when it cannot be
     * used.
     *
     * <p>Deliberately forgiving: a missing driver jar or a locked file prints
     * the reason and the caller continues on CSV. A persistence problem must
     * never stop the simulator from starting.
     */
    private static JdbcStore openDatabase(Renderer out) {
        if (!JdbcStore.driverAvailable()) {
            out.warn("H2 driver not found on the classpath.");
            out.note("Run through run.bat (which adds lib\\h2.jar), or continue with CSV.");
            return null;
        }
        try {
            JdbcStore db = new JdbcStore(JdbcStore.DEFAULT_URL);
            db.initialise();
            return db;
        } catch (java.sql.SQLException failure) {
            out.warn("Database unavailable: " + failure.getMessage());
            out.note("Falling back to CSV storage.");
            return null;
        }
    }

    /**
     * Populates the in-memory services from the database.
     *
     * <p>The database is the source of truth in this mode, and the services were
     * built over it, so every later save goes straight back to it — there is no
     * second copy to keep in step.
     *
     * <p>When the database is empty, whatever is on disk is imported once so the
     * first {@code --jdbc} run never starts from an empty simulator.
     */
    private static void loadFromDatabase(JdbcStore db, DataStore csv, ContactService contacts,
                                         AlertService alerts, Renderer out, boolean databaseEmpty)
            throws IOException, InvalidContactException {

        if (!databaseEmpty) {
            // Reads through the store, so memory and database cannot diverge.
            contacts.load();
            alerts.load();
            out.info("Loaded " + contacts.all().size() + " contact(s) and "
                    + alerts.all().size() + " alert(s) from the database.");
            return;
        }

        if (csv.exists()) {
            // First run against an empty database: adopt the CSV files.
            try {
                db.saveContacts(csv.loadContacts());
                db.saveAlerts(csv.loadAlertsWithNotifications());
            } catch (java.sql.SQLException failure) {
                out.warn("Could not import the CSV files: " + failure.getMessage());
                return;
            }
            contacts.load();
            alerts.load();
            out.info("Database was empty - imported " + contacts.all().size()
                    + " contact(s) and " + alerts.all().size() + " alert(s) from CSV.");
        } else {
            contacts.seedDefaults();
            contacts.save();
            alerts.save();
            out.info("Database was empty - registered " + contacts.all().size()
                    + " built-in contact(s).");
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
