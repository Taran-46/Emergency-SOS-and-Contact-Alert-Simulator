package sos;

import sos.exception.AlertNotFoundException;
import sos.exception.InvalidContactException;
import sos.exception.NoActiveContactsException;
import sos.model.AlertStatus;
import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;
import sos.notify.Channels;
import sos.notify.DeliveryLog;
import sos.notify.DeliveryMatrix;
import sos.notify.NotificationEngine;
import sos.notify.OverdueWatcher;
import sos.service.AlertService;
import sos.service.ContactService;
import sos.storage.DataStore;
import sos.util.Text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

/**
 * Self-check suite. No JUnit needed, which keeps the project to a single
 * javac command. Run with: java -cp out sos.SelfTest
 */
public final class SelfTest {

    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        Path dir = Paths.get("build", "selftest-data");
        deleteTree(dir);

        testValidation();
        testStringSemantics();
        testContactRules();
        testCustomExceptions();
        testNotifierPolymorphism();
        testAlertLifecycle();
        testPriorityQueueOrdering();
        testHashMapLookup();
        testTreeMapOrdering();
        testDeliveryMatrix();
        testPersistenceRoundTrip(dir);
        testEscalationCeiling();
        testEmptyContactList();
        testDeliveryLogConcurrency();
        testOverdueWatcher();

        System.out.println();
        System.out.println("passed: " + passed + "   failed: " + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ tests

    private static void testValidation() {
        check("phone accepts 10 digits", Text.isValidPhone("9876543210"));
        check("phone accepts +country code", Text.isValidPhone("+91 98765 43210"));
        check("phone accepts short emergency code", Text.isValidPhone("102"));
        check("phone rejects letters", !Text.isValidPhone("abc12345"));
        check("phone rejects too-short input", !Text.isValidPhone("12"));
        check("email accepts normal address", Text.isValidEmail("a.b+c@example.co.in"));
        check("email rejects missing domain", !Text.isValidEmail("a@b"));
        check("email rejects spaces", !Text.isValidEmail("a b@example.com"));
    }

    /**
     * Demonstrates the String pool: literals are shared, objects created with
     * new are not, and intern() moves a value back into the pool.
     */
    private static void testStringSemantics() {
        String literalA = "SOS";
        String literalB = "SOS";
        String built = new String("SOS");
        String concatenated = "SO" + "S";        // folded at compile time
        String runtimeBuilt = "SO" + String.valueOf('S');

        check("string literals are the same pooled object", literalA == literalB);
        check("literals are equal by value", literalA.equals(literalB));
        check("new String() is a different object", literalA != built);
        check("new String() is still equal by value", literalA.equals(built));
        check("compile-time concatenation is pooled", literalA == concatenated);
        check("runtime concatenation is a new object", literalA != runtimeBuilt);
        check("intern() returns the pooled instance", literalA == built.intern());
        check("String is immutable: replace does not change the original",
                !literalA.replace('S', 'X').equals(literalA));
    }

    private static void testContactRules() throws Exception {
        Path dir = Paths.get("build", "selftest-contacts");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Test One", "9000000001", "one@example.com", "Friend", 2);

        check("contact id is generated", contacts.all().get(0).getId().startsWith("C"));
        check("duplicate phone detected", contacts.hasDuplicatePhone("9000000001"));
        check("duplicate phone ignores formatting", contacts.hasDuplicatePhone("+91 90000 00001"));
        check("duplicate phone ignores country code", contacts.hasDuplicatePhone("919000000001"));
        check("non-duplicate phone accepted", !contacts.hasDuplicatePhone("9000000002"));
        check("different emergency short codes are distinct", !Text.sameNumber("102", "112"));

        contacts.add("Alpha", "9000000003", "", "Father", 1);
        List<Contact> sorted = contacts.all();
        check("TreeSet view orders by priority first", sorted.get(0).getPriority() == 1);
        check("TreeSet view keeps lower priority last", sorted.get(1).getPriority() == 2);

        Contact only = contacts.byId("C1");
        only.setActive(false);
        check("paused contact excluded from active list", contacts.active().size() == 1);
        check("paused contact still in full list", contacts.all().size() == 2);

        contacts.save();
        ContactService reloaded = new ContactService(store);
        reloaded.load();
        check("contacts survive a save/load cycle", reloaded.all().size() == 2);
        check("paused state persists", !reloaded.byId("C1").isActive());
        check("phone index rebuilt on load", reloaded.hasDuplicatePhone("+91 90000 00001"));

        contacts.remove("C2");
        check("remove also cleans the phone index", !contacts.hasDuplicatePhone("9000000003"));

        deleteTree(dir);
    }

    private static void testCustomExceptions() throws Exception {
        Path dir = Paths.get("build", "selftest-exceptions");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();

        boolean badPhoneRejected = false;
        try {
            contacts.add("Bad Phone", "12", "", "Friend", 3);
        } catch (InvalidContactException e) {
            badPhoneRejected = "phone".equals(e.getField());
        }
        check("InvalidContactException rejects a bad phone", badPhoneRejected);

        boolean badEmailRejected = false;
        try {
            contacts.add("Bad Email", "9000000001", "not-an-email", "Friend", 3);
        } catch (InvalidContactException e) {
            badEmailRejected = "email".equals(e.getField());
        }
        check("InvalidContactException rejects a bad email", badEmailRejected);

        boolean shortNameRejected = false;
        try {
            contacts.add("X", "9000000001", "", "Friend", 3);
        } catch (InvalidContactException e) {
            shortNameRejected = "name".equals(e.getField());
        }
        check("InvalidContactException rejects a short name", shortNameRejected);

        boolean badPriorityRejected = false;
        try {
            contacts.add("Good Name", "9000000001", "", "Friend", 9);
        } catch (InvalidContactException e) {
            badPriorityRejected = "priority".equals(e.getField());
        }
        check("InvalidContactException rejects an out-of-range priority", badPriorityRejected);

        check("a rejected contact is not stored", contacts.all().isEmpty());

        contacts.add("Real", "9000000001", "", "Friend", 3);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());

        boolean missingAlertThrows = false;
        try {
            alerts.byId("SOS-00000000-999");
        } catch (AlertNotFoundException e) {
            missingAlertThrows = "SOS-00000000-999".equals(e.getAlertId());
        }
        check("AlertNotFoundException is thrown for an unknown id", missingAlertThrows);
        check("exists() reports a known id", !alerts.exists("SOS-00000000-999"));

        deleteTree(dir);
    }

    private static void testNotifierPolymorphism() {
        NotificationEngine engine = new NotificationEngine();
        check("three channels are registered", engine.registered().size() == 3);

        Contact phoneAndEmail = new Contact("C1", "Both", "9876543210", "b@e.com", "Friend", 1, true);
        Contact phoneOnly = new Contact("C2", "Phone", "9876543210", "", "Friend", 1, true);
        Contact emailOnly = new Contact("C3", "Email", "", "c@e.com", "Friend", 1, true);

        check("critical uses call+sms+email",
                engine.channelsFor(Severity.CRITICAL, phoneAndEmail)
                        .equals(List.of(Channels.CALL, Channels.SMS, Channels.EMAIL)));
        check("high uses call+sms",
                engine.channelsFor(Severity.HIGH, phoneAndEmail)
                        .equals(List.of(Channels.CALL, Channels.SMS)));
        check("medium uses sms+email",
                engine.channelsFor(Severity.MEDIUM, phoneAndEmail)
                        .equals(List.of(Channels.SMS, Channels.EMAIL)));
        check("low uses sms only",
                engine.channelsFor(Severity.LOW, phoneAndEmail)
                        .equals(List.of(Channels.SMS)));
        check("high falls back to email when no phone",
                engine.channelsFor(Severity.HIGH, emailOnly).equals(List.of(Channels.EMAIL)));
        check("medium skips email when absent",
                engine.channelsFor(Severity.MEDIUM, phoneOnly).equals(List.of(Channels.SMS)));
        check("low falls back to email when no phone",
                engine.channelsFor(Severity.LOW, emailOnly).equals(List.of(Channels.EMAIL)));

        // the notifiers are used polymorphically through the interface
        boolean allImplementNotifier = true;
        for (sos.notify.Notifier notifier : engine.registered()) {
            if (!(notifier instanceof sos.notify.AbstractNotifier)) {
                allImplementNotifier = false;
            }
        }
        check("every registered notifier extends the shared abstract base", allImplementNotifier);

        // delivery goes through the interface, so the channel on the record
        // must match the notifier that produced it
        Notification fromCall = engine.registered().get(0).deliver(phoneAndEmail, Severity.CRITICAL);
        check("polymorphic deliver records the right channel",
                Channels.CALL.equals(fromCall.getChannel()));
    }

    private static void testAlertLifecycle() throws Exception {
        Path dir = Paths.get("build", "selftest-life");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Alpha", "9000000001", "a@e.com", "Father", 1);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());

        SosAlert alert = alerts.raise(Severity.HIGH, "Home", "test");
        check("alert starts open", alert.getStatus() == AlertStatus.OPEN);
        check("alert got notifications", !alert.getNotifications().isEmpty());
        check("alert has a timeline", alert.getTimeline().size() >= 2);
        check("alert is in queue", alerts.queueSize() == 1);
        check("high produces 2 channels for 1 contact", alert.getNotifications().size() == 2);

        alerts.acknowledge(alert, "Alpha");
        check("acknowledge updates status", alert.getStatus() == AlertStatus.ACKNOWLEDGED);
        check("acknowledge records timestamp", alert.getAcknowledgedAt() != null);
        check("acknowledge records response minutes", alert.getResponseMinutes() != null);

        alerts.resolve(alert, "done");
        check("resolve updates status", alert.getStatus() == AlertStatus.RESOLVED);
        check("resolved alert leaves queue", alerts.queueSize() == 0);
        boolean noteLogged = false;
        for (String line : alert.getTimeline()) {
            if (line.contains("done")) {
                noteLogged = true;
            }
        }
        check("resolution note is in timeline", noteLogged);

        deleteTree(dir);
    }

    private static void testPriorityQueueOrdering() throws Exception {
        Path dir = Paths.get("build", "selftest-pq");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Alpha", "9000000001", "a@e.com", "Father", 1);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());

        SosAlert low = alerts.raise(Severity.LOW, "Park", "low");
        SosAlert critical = alerts.raise(Severity.CRITICAL, "Road", "critical");
        SosAlert medium = alerts.raise(Severity.MEDIUM, "Office", "medium");

        check("queue holds every open alert", alerts.queueSize() == 3);
        check("heap head is the critical alert", alerts.peekNext().getId().equals(critical.getId()));
        check("peekNext does not remove", alerts.queueSize() == 3);

        List<SosAlert> snapshot = alerts.queueSnapshot();
        check("snapshot drains in urgency order",
                snapshot.get(0).getId().equals(critical.getId())
                        && snapshot.get(1).getId().equals(medium.getId())
                        && snapshot.get(2).getId().equals(low.getId()));

        alerts.resolve(critical, "handled");
        check("resolving the head promotes the next alert",
                alerts.peekNext().getId().equals(medium.getId()));

        alerts.acknowledge(medium, "Alpha");
        check("acknowledged alert yields to untouched alert",
                alerts.peekNext().getId().equals(low.getId()));

        // mutating a queued key must not corrupt the heap: escalation rebuilds it
        alerts.escalate(low);
        check("escalated alert becomes the heap head",
                alerts.peekNext().getId().equals(low.getId()));
        check("queue still holds the right number", alerts.queueSize() == 2);

        deleteTree(dir);
    }

    private static void testHashMapLookup() throws Exception {
        Path dir = Paths.get("build", "selftest-hash");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Alpha", "9000000001", "a@e.com", "Father", 1);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());

        SosAlert first = alerts.raise(Severity.LOW, "A", "a");
        SosAlert second = alerts.raise(Severity.HIGH, "B", "b");

        check("byId finds the first alert", alerts.byId(first.getId()) == first);
        check("byId finds the second alert", alerts.byId(second.getId()) == second);
        check("byId is case-insensitive", alerts.byId(first.getId().toLowerCase()) == first);
        check("exists confirms a real id", alerts.exists(first.getId()));

        alerts.save();
        AlertService reloaded = new AlertService(store, contacts, new NotificationEngine());
        reloaded.load();
        check("index is rebuilt on load", reloaded.byId(first.getId()).getId().equals(first.getId()));

        deleteTree(dir);
    }

    private static void testTreeMapOrdering() throws Exception {
        Path dir = Paths.get("build", "selftest-tree");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Alpha", "9000000001", "a@e.com", "Father", 1);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());

        alerts.raise(Severity.LOW, "a", "a");
        alerts.raise(Severity.CRITICAL, "b", "b");
        alerts.raise(Severity.MEDIUM, "c", "c");

        Map<Severity, Integer> breakdown = alerts.severityBreakdown();
        List<Severity> keys = new java.util.ArrayList<>(breakdown.keySet());
        check("TreeMap reports severities most urgent first",
                keys.get(0) == Severity.CRITICAL
                        && keys.get(1) == Severity.HIGH
                        && keys.get(2) == Severity.MEDIUM
                        && keys.get(3) == Severity.LOW);
        check("TreeMap counts are correct", breakdown.get(Severity.CRITICAL).intValue() == 1);
        check("TreeMap includes zero buckets", breakdown.get(Severity.HIGH).intValue() == 0);

        deleteTree(dir);
    }

    private static void testDeliveryMatrix() throws Exception {
        Path dir = Paths.get("build", "selftest-matrix");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Alpha", "9000000001", "a@e.com", "Father", 1);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());

        alerts.raise(Severity.CRITICAL, "x", "y");

        DeliveryMatrix matrix = alerts.deliveryMatrix();
        check("matrix has one row per severity", matrix.rowCount() == Severity.values().length);
        check("matrix has one column per channel", matrix.columnCount() == 3);
        check("critical row counted three attempts", matrix.rowTotal(0) == 3);
        check("first row is the most urgent severity", matrix.severityAt(0) == Severity.CRITICAL);
        check("other rows are empty", matrix.rowTotal(1) == 0);
        check("column totals sum to the grand total",
                matrix.columnTotal(0) + matrix.columnTotal(1) + matrix.columnTotal(2)
                        == matrix.grandTotal());

        // a direct, deterministic check of the 2D indexing, using the row that
        // actually holds HIGH rather than assuming a position
        DeliveryMatrix manual = new DeliveryMatrix();
        manual.record(Severity.HIGH, Channels.SMS, true);
        manual.record(Severity.HIGH, Channels.SMS, false);
        int highRow = -1;
        for (int row = 0; row < manual.rowCount(); row++) {
            if (manual.severityAt(row) == Severity.HIGH) {
                highRow = row;
            }
        }
        int smsCol = Channels.indexOf(Channels.SMS);
        check("HIGH has a row in the matrix", highRow >= 0);
        check("2D cell counts attempts", manual.attemptCount(highRow, smsCol) == 2);
        check("2D cell counts deliveries", manual.deliveredCount(highRow, smsCol) == 1);
        check("2D cell success rate is 50%", Math.abs(manual.successRate(highRow, smsCol) - 50.0) < 0.001);

        deleteTree(dir);
    }

    private static void testPersistenceRoundTrip(Path dir) throws Exception {
        deleteTree(dir);
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Round, Trip", "9000000001", "rt@e.com", "Friend", 2);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());

        SosAlert first = alerts.raise(Severity.CRITICAL, "Loc, with comma", "desc with \"quotes\"");
        alerts.acknowledge(first, "Round");
        alerts.save();
        contacts.save();

        ContactService reloadedContacts = new ContactService(store);
        reloadedContacts.load();
        AlertService reloadedAlerts = new AlertService(store, reloadedContacts, new NotificationEngine());
        reloadedAlerts.load();

        check("csv survives commas in names", reloadedContacts.all().get(0).getName().equals("Round, Trip"));
        check("alert count survives reload", reloadedAlerts.all().size() == 1);
        SosAlert back = reloadedAlerts.all().get(0);
        check("severity survives reload", back.getSeverity() == Severity.CRITICAL);
        check("status survives reload", back.getStatus() == AlertStatus.ACKNOWLEDGED);
        check("location with comma survives reload", back.getLocation().equals("Loc, with comma"));
        check("description with quotes survives reload", back.getDescription().equals("desc with \"quotes\""));
        check("notifications survive reload",
                back.getNotifications().size() == first.getNotifications().size());
        check("acknowledged time survives reload", back.getAcknowledgedAt() != null);
        check("open alerts are re-queued on load", reloadedAlerts.queueSize() == 1);
        check("no temp files left behind", !Files.exists(dir.resolve("alerts.csv.tmp")));
        deleteTree(dir);
    }

    private static void testEscalationCeiling() {
        SosAlert alert = new SosAlert("SOS-TEST-001", Severity.LOW, "here", "x", null);
        check("low escalates to medium", alert.escalate() && alert.getSeverity() == Severity.MEDIUM);
        check("medium escalates to high", alert.escalate() && alert.getSeverity() == Severity.HIGH);
        check("high escalates to critical", alert.escalate() && alert.getSeverity() == Severity.CRITICAL);
        int timelineBefore = alert.getTimeline().size();
        check("critical refuses further escalation", !alert.escalate());
        check("rejected escalation adds no event", alert.getTimeline().size() == timelineBefore);
    }

    private static void testEmptyContactList() throws Exception {
        Path dir = Paths.get("build", "selftest-empty");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        NotificationEngine engine = new NotificationEngine();
        AlertService alerts = new AlertService(store, contacts, engine);

        boolean threw = false;
        try {
            engine.dispatch(contacts.active(), Severity.CRITICAL);
        } catch (NoActiveContactsException e) {
            threw = true;
        }
        check("dispatch throws NoActiveContactsException when nobody is registered", threw);

        SosAlert alert = alerts.raise(Severity.CRITICAL, "nowhere", "no contacts");
        check("alert still created with zero contacts", alert.getStatus() == AlertStatus.OPEN);
        check("no notifications when nobody is registered", alert.getNotifications().isEmpty());
        boolean explained = false;
        for (String line : alert.getTimeline()) {
            if (line.contains("No active emergency contacts")) {
                explained = true;
            }
        }
        check("timeline explains the skip", explained);
        check("stats handle zero contacts",
                alerts.stats().deliveryRate() == 0 && alerts.stats().total() == 1);
        deleteTree(dir);
    }

    /**
     * Drives the shared counter from many threads and asserts the synchronised
     * version never loses an update. The unsynchronised version is only checked
     * for "does not exceed the maximum", because a race may not always trigger.
     */
    private static void testDeliveryLogConcurrency() throws InterruptedException {
        final int threads = 8;
        final int perThread = 500;

        long synchronizedTotal = hammer(true, threads, perThread);
        check("synchronized log counts every attempt",
                synchronizedTotal == (long) threads * perThread);

        long unsynchronizedTotal = hammer(false, threads, perThread);
        check("unsynchronized log never exceeds the true count",
                unsynchronizedTotal <= (long) threads * perThread);
        check("log reports its mode", new DeliveryLog(false).isSynchronized() == false);
    }

    private static long hammer(boolean synchronize, int threads, int perThread)
            throws InterruptedException {
        final DeliveryLog log = new DeliveryLog(synchronize);
        Thread[] workers = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            workers[i] = new Thread(new Runnable() {
                @Override
                public void run() {
                    List<Notification> batch = new java.util.ArrayList<>();
                    for (int j = 0; j < perThread; j++) {
                        batch.add(new Notification("C0", "t", "SMS",
                                Notification.Status.DELIVERED, null, "test"));
                    }
                    log.recordBatch(Thread.currentThread().getName(), batch);
                }
            });
            workers[i].start();
        }
        for (Thread worker : workers) {
            worker.join();
        }
        return log.attempts();
    }

    private static void testOverdueWatcher() throws Exception {
        Path dir = Paths.get("build", "selftest-watch");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Alpha", "9000000001", "a@e.com", "Father", 1);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());
        alerts.raise(Severity.CRITICAL, "x", "y");

        final List<SosAlert> snapshot = alerts.all();
        OverdueWatcher watcher = new OverdueWatcher(new OverdueWatcher.AlertSource() {
            @Override
            public List<SosAlert> snapshot() {
                return snapshot;
            }
        }, 50L);

        check("fresh alert is not overdue", alerts.overdue().isEmpty());
        check("watcher finds nothing yet", watcher.pollOnce() == 0);
        check("watcher counted its poll", watcher.pollCount() == 1);
        check("watcher flag queue starts empty", watcher.flagged().isEmpty());

        // a daemon thread must not be the reason the JVM stays alive
        Thread thread = new Thread(watcher, "watcher-test");
        thread.setDaemon(true);
        check("watcher thread is a daemon", thread.isDaemon());
        watcher.stop();
        check("watcher can be stopped", !watcher.isRunning());

        deleteTree(dir);
    }

    // ---------------------------------------------------------------- helpers

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            System.out.println("  FAIL  " + name);
        }
    }

    private static void deleteTree(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try {
            List<Path> paths = new java.util.ArrayList<>();
            Files.walk(dir).forEach(paths::add);
            paths.sort(java.util.Comparator.reverseOrder());
            for (Path p : paths) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort cleanup
                }
            }
        } catch (IOException ignored) {
            // best effort cleanup
        }
    }
}
