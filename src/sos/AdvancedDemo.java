package sos;

import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;
import sos.notify.DeliveryQueue;
import sos.notify.DeliveryQueue.Task;
import sos.service.AlertAnalytics;
import sos.service.AlertService;
import sos.service.ContactService;
import sos.storage.DataStore;
import sos.storage.JdbcStore;
import sos.storage.TextExporter;
import sos.ui.Renderer;
import sos.util.Page;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Set;

/**
 * Scripted demonstration of the JDBC layer, the producer-consumer queue and the
 * pagination helper. Run with {@code --advanced}.
 *
 * <p>Split out from {@code Demo} so the main walkthrough stays short and this one
 * can spend its time on the concepts it is meant to show.
 */
public final class AdvancedDemo {

    private AdvancedDemo() {
    }

    public static void run(ContactService contacts, AlertService alerts,
                           Renderer out, DataStore store) {
        out.header("Advanced demo - JDBC, producer-consumer, streams and paging");

        sectionOneJdbc(alerts, contacts, out);
        sectionTwoQueue(out);
        sectionThreeStreams(alerts, out);
        sectionFourPaging(contacts, alerts, out);
        sectionFiveExport(alerts, store, out);
    }

    // ------------------------------------------------------------------ JDBC

    private static void sectionOneJdbc(AlertService alerts, ContactService contacts, Renderer out) {
        out.section("Step 1: JDBC persistence with an embedded H2 database");

        if (!JdbcStore.driverAvailable()) {
            out.warn("H2 driver not on the classpath. Run via run.bat, which adds lib\\h2.jar.");
            out.note("Skipping the JDBC section; CSV persistence is unaffected.");
            return;
        }

        try {
            JdbcStore db = new JdbcStore(JdbcStore.DEFAULT_URL);
            out.note("JDBC URL: " + db.url());
            db.initialise();
            out.info("Schema created (contacts, alerts, notifications).");

            db.clear();
            db.saveContacts(contacts.all());
            db.saveAlerts(alerts.all());
            int[] saved = db.rowCounts();
            out.info("Saved -> contacts=" + saved[0] + " alerts=" + saved[1]
                    + " notifications=" + saved[2]);

            // read back through a different code path from the one that wrote it
            List<Contact> readContacts = db.loadContacts();
            List<sos.model.SosAlert> readAlerts = db.loadAlerts();
            out.info("Read back -> contacts=" + readContacts.size()
                    + " alerts=" + readAlerts.size());

            int notifications = 0;
            for (sos.model.SosAlert a : readAlerts) {
                notifications += a.getNotifications().size();
            }
            out.info("Notifications re-attached -> " + notifications);

            if (!readAlerts.isEmpty()) {
                sos.model.SosAlert first = readAlerts.get(0);
                out.note("Round trip check: " + first.getId() + " "
                        + first.getSeverity() + " " + first.getStatus()
                        + " at \"" + first.getLocation() + "\"");
            }
            out.note("Every value above went through a PreparedStatement with ? binding,");
            out.note("so no user text is ever concatenated into SQL.");
        } catch (java.sql.SQLException failure) {
            out.warn("JDBC failed: " + failure.getMessage());
            out.note("CSV persistence is unaffected; the application continues normally.");
        }
    }

    // -------------------------------------------------------------- queue

    private static void sectionTwoQueue(Renderer out) {
        out.section("Step 2: Producer-consumer with wait() and notifyAll()");

        int capacity = 4;
        int producers = 2;
        int perProducer = 6;
        DeliveryQueue queue = new DeliveryQueue(capacity);
        out.note("Bounded queue, capacity " + capacity + ", " + producers
                + " producers x " + perProducer + " tasks.");

        List<Thread> threads = new ArrayList<>();
        for (int p = 0; p < producers; p++) {
            final int id = p;
            Thread producer = new Thread(() -> {
                try {
                    for (int i = 0; i < perProducer; i++) {
                        queue.put(new Task("SOS-DEMO-" + (id + 1), "C" + (i + 1),
                                "Contact " + (i + 1), i % 2 == 0 ? "CALL" : "SMS"));
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }, "producer-" + p);
            threads.add(producer);
        }

        final int expected = producers * perProducer;
        Thread consumer = new Thread(() -> {
            try {
                while (true) {
                    Task task = queue.take();
                    if (task == null) {
                        return;      // closed and drained
                    }
                    Thread.sleep(5);  // pretend to deliver
                    queue.markProcessed(task);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }, "consumer-0");

        for (Thread t : threads) {
            t.start();
        }
        consumer.start();

        for (Thread t : threads) {
            try {
                t.join();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        // every producer is done, so the queue can be shut down
        queue.close();
        try {
            consumer.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }

        out.info("Produced " + expected + ", consumed " + queue.processed().size());
        out.info("Peak occupancy " + queue.highWaterMark() + "/" + capacity
                + " (bounded: it never exceeded capacity)");
        out.info("Producer blocks: " + queue.producerWaits()
                + "   Consumer blocks: " + queue.consumerWaits());
        out.note("Producers blocked only when the queue was full, consumers only when empty.");
        out.note("close() calls notifyAll() so no thread is left waiting forever.");
    }

    // -------------------------------------------------------------- streams

    private static void sectionThreeStreams(AlertService alerts, Renderer out) {
        out.section("Step 3: Stream-based reporting");

        List<sos.model.SosAlert> all = alerts.all();
        out.note("Severity counts (groupingBy + counting):");
        for (Map.Entry<Severity, Long> e : sos.service.AlertAnalytics.countBySeverity(all).entrySet()) {
            out.note("  " + e.getKey() + " = " + e.getValue());
        }

        out.note("");
        out.note("Attempts per channel (flatMap + groupingBy):");
        for (Map.Entry<String, Long> e : sos.service.AlertAnalytics.attemptsByChannel(all).entrySet()) {
            out.note("  " + e.getKey() + " = " + e.getValue());
        }

        out.note("");
        Map<String, Double> rates = sos.service.AlertAnalytics.deliveryRateByChannel(all);
        if (rates.isEmpty()) {
            out.note("No delivery data yet.");
        } else {
            out.note("Delivery rate per channel (averagingDouble):");
            for (Map.Entry<String, Double> e : rates.entrySet()) {
                out.note(String.format("  %-6s %5.1f%%", e.getKey(), e.getValue()));
            }
        }

        out.note("");
        out.note("Distinct contacts per channel (mapping + toSet removes duplicates):");
        Map<String, Set<String>> byChannel = sos.service.AlertAnalytics.contactsByChannel(all);
        for (Map.Entry<String, Set<String>> e : byChannel.entrySet()) {
            out.note("  " + e.getKey() + " -> " + e.getValue().size() + " distinct");
        }

        out.note("");
        out.note("Severity summary: " + sos.service.AlertAnalytics.severitySummary(all));
        out.note("Total attempts: " + sos.service.AlertAnalytics.totalAttempts(all));
        out.note("Busiest channel: "
                + sos.service.AlertAnalytics.busiestChannel(all).orElse("none yet"));
        out.note("Recent ids (sorted + limit + joining): "
                + sos.service.AlertAnalytics.recentIds(all, 3));
    }

    // -------------------------------------------------------------- paging

    private static void sectionFourPaging(ContactService contacts, AlertService alerts, Renderer out) {
        out.section("Step 4: Generic paging with an Iterator");

        int size = 2;
        Page<Contact> page = Page.of(contacts.all(), 2, size);
        out.note("Contacts, page size " + size + " -> " + page);
        for (Contact c : page.content()) {
            out.note("  " + c.getId() + "  " + c.getName() + "  (priority " + c.getPriority() + ")");
        }

        out.note("");
        out.note("A page number past the end is clamped, not empty:");
        Page<Contact> clamped = Page.of(contacts.all(), 99, size);
        out.note("  asked for 99 -> " + clamped);

        out.note("");
        out.note("Reversed walk with a ListIterator (forward is Iterator, backward is List):");
        List<SosAlert> all = alerts.all();
        if (all.isEmpty()) {
            out.note("  (no alerts)");
            return;
        }
        SosAlert first = all.get(0);
        List<Notification> deliveries = first.getNotifications();
        out.note("  Alert " + first.getId() + " holds " + deliveries.size() + " deliveries.");

        ListIterator<Notification> listIterator = deliveries.listIterator(deliveries.size());
        int shown = 0;
        while (listIterator.hasPrevious() && shown < 3) {
            Notification n = listIterator.previous();
            out.note("  " + (++shown) + ". " + n.getChannel() + " -> " + n.getContactName()
                    + " [" + n.getStatus() + "]  index " + listIterator.previousIndex());
        }

        out.note("  Forward pass starts at index " + deliveries.listIterator().nextIndex() + ".");
        out.note("A ListIterator can move both ways and report its own index; a plain");
        out.note("Iterator only moves forward, which is all the timeline needs.");
    }

    // -------------------------------------------------------------- export

    private static void sectionFiveExport(AlertService alerts, DataStore store, Renderer out) {
        out.section("Step 5: Text export and re-import with StreamTokenizer");

        List<SosAlert> all = alerts.all();
        if (all.isEmpty()) {
            out.note("(no alerts to export)");
            return;
        }

        File target = new File(store.directory().toFile(), "alerts-export.txt");
        try {
            TextExporter.export(all, target);
            out.info("File written: " + target.getPath() + " (" + target.length() + " bytes)");

            List<SosAlert> readBack = TextExporter.read(target);
            int notifications = 0;
            for (SosAlert a : readBack) {
                notifications += a.getNotifications().size();
            }
            out.info("Re-imported " + readBack.size() + " alert(s) and "
                    + notifications + " notification(s)");

            if (!readBack.isEmpty()) {
                SosAlert first = readBack.get(0);
                out.note("First record: " + first.getId() + " " + first.getSeverity()
                        + " " + first.getStatus());
                out.note("Location preserved: \"" + first.getLocation() + "\"");
            }
            out.note("Reader used FileReader + StreamTokenizer with '#' as the comment char,");
            out.note("so a log can be annotated by hand and still import cleanly.");
        } catch (IOException failure) {
            out.warn("Export failed: " + failure.getMessage());
        }
    }
}
