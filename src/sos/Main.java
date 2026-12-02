package sos;

import sos.exception.InvalidContactException;
import sos.notify.DeliveryLog;
import sos.notify.NotificationEngine;
import sos.notify.OverdueWatcher;
import sos.service.AlertService;
import sos.service.ContactService;
import sos.storage.DataStore;
import sos.ui.Menu;
import sos.ui.Renderer;
import sos.util.Console;
import sos.util.Style;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Entry point.
 *
 *   java -cp out sos.Main              interactive console
 *   java -cp out sos.Main --demo       scripted walkthrough, then exit
 *   java -cp out sos.Main --race       concurrency demonstration (race + fix)
 *   java -cp out sos.Main --reset      wipe saved data first
 *   java -cp out sos.Main --no-color   disable ANSI colour
 */
public class Main {

    public static void main(String[] args) {
        boolean demo = false;
        boolean reset = false;
        boolean race = false;

        for (String arg : args) {
            switch (arg.toLowerCase()) {
                case "--demo":
                    demo = true;
                    break;
                case "--race":
                    race = true;
                    break;
                case "--reset":
                    reset = true;
                    break;
                case "--no-color":
                    System.setProperty("sos.color", "false");
                    break;
                default:
                    System.out.println("Unknown option: " + arg);
                    System.out.println("Usage: java -cp out sos.Main [--demo] [--race] [--reset] [--no-color]");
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
            if (store.exists()) {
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

        startOverdueWatcher(alerts, out);
        new Menu(new Console(), out, contacts, alerts, saveHook).run();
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
