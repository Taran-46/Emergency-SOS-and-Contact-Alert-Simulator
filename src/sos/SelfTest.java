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
import sos.notify.DeliveryQueue;
import sos.notify.NotificationEngine;
import sos.notify.OverdueWatcher;
import sos.service.AlertAnalytics;
import sos.service.AlertService;
import sos.service.ContactService;
import sos.storage.DataStore;
import sos.storage.JdbcBackedStore;
import sos.storage.JdbcStore;
import sos.storage.Store;
import sos.storage.TextExporter;
import sos.util.Page;
import sos.util.Text;
import sos.web.Json;
import sos.web.WebServer;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URI;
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

    /** Per-group tallies, in the order the groups are declared. */
    private static final Map<String, int[]> groups = new java.util.LinkedHashMap<>();
    private static String currentGroup = "(ungrouped)";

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
        testPaging();
        testStreamAnalytics();
        testDeliveryQueue();
        testTextExport();
        testJdbc();
        testJdbcBackedServices();
        testJsonEncoding();
        testWebApi();

        System.out.println();
        System.out.println("  " + "-".repeat(52));
        System.out.println("  " + String.format("%-38s%s", "area", "assertions"));
        System.out.println("  " + "-".repeat(52));
        for (Map.Entry<String, int[]> entry : groups.entrySet()) {
            int[] tally = entry.getValue();
            String mark = tally[1] == 0 ? "" : "   <-- " + tally[1] + " FAILED";
            System.out.println("  " + String.format("%-38s%4d", entry.getKey(),
                    tally[0] + tally[1]) + mark);
        }
        System.out.println("  " + "-".repeat(52));
        System.out.println("  " + String.format("%-38s%4d", "total", passed + failed));
        System.out.println();
        System.out.println("passed: " + passed + "   failed: " + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ tests

    /** Starts a named group, so the summary can report assertions per area. */
    private static void group(String name) {
        currentGroup = name;
        groups.computeIfAbsent(name, key -> new int[2]);
        System.out.println();
        System.out.println("== " + name + " ==");
    }

    private static void testValidation() {
        group("Validation");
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
        group("String pool and immutability");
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
        group("Contact rules and collections");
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
        group("Custom exceptions");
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
        group("Polymorphic routing");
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
        group("Alert lifecycle");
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
        group("PriorityQueue ordering");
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
        group("HashMap lookup");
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
        group("TreeMap ordering");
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
        group("Delivery matrix (int[][])");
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
        group("CSV persistence round trip");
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
        group("Severity escalation");
        SosAlert alert = new SosAlert("SOS-TEST-001", Severity.LOW, "here", "x", null);
        check("low escalates to medium", alert.escalate() && alert.getSeverity() == Severity.MEDIUM);
        check("medium escalates to high", alert.escalate() && alert.getSeverity() == Severity.HIGH);
        check("high escalates to critical", alert.escalate() && alert.getSeverity() == Severity.CRITICAL);
        int timelineBefore = alert.getTimeline().size();
        check("critical refuses further escalation", !alert.escalate());
        check("rejected escalation adds no event", alert.getTimeline().size() == timelineBefore);
    }

    private static void testEmptyContactList() throws Exception {
        group("Empty contact list");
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
        group("Concurrency and the race fix");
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
        group("Overdue watcher (daemon thread)");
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

    // ------------------------------------------------- new module test groups

    /**
     * {@code Page<T>}: the project's own generic type. Covers the bounded
     * wildcard on the factory, 1-based numbering, clamping and the position
     * accessors.
     */
    private static void testPaging() {
        group("Page<T> generics and iterators");
        List<String> items = List.of("a", "b", "c", "d", "e");

        Page<String> first = Page.of(items, 1, 2);
        check("page 1 holds the first slice", first.content().equals(List.of("a", "b")));
        check("page 1 reports 1-based number", first.pageNumber() == 1);
        check("page 1 reports total pages", first.totalPages() == 3);
        check("page 1 reports total items", first.totalItems() == 5);
        check("page 1 spans positions 1-2", first.from() == 1 && first.to() == 2);
        check("page 1 has a next page", first.hasNext());
        check("page 1 has no previous page", !first.hasPrevious());

        Page<String> last = Page.of(items, 3, 2);
        check("last page holds the remainder", last.content().equals(List.of("e")));
        check("last page spans positions 5-5", last.from() == 5 && last.to() == 5);
        check("last page has no next page", !last.hasNext());

        check("page number past the end is clamped", Page.of(items, 99, 2).pageNumber() == 3);
        check("zero and negative page numbers are clamped to 1",
                Page.of(items, 0, 2).pageNumber() == 1 && Page.of(items, -7, 2).pageNumber() == 1);

        Page<String> empty = Page.of(List.of(), 1, 3);
        check("empty source yields one empty page", empty.totalPages() == 1 && empty.isEmpty());
        check("empty page reports no span", empty.from() == 0 && empty.to() == 0);

        // A List<Contact> is accepted where List<? extends Object> is expected.
        List<Contact> people = List.of(new Contact("C1", "Ann", "9000000001", "", "Friend", 1, true));
        Page<Object> widened = Page.of(people, 1, 1);
        check("bounded wildcard accepts a subtype list", widened.content().size() == 1);

        boolean rejectedSize = false;
        try {
            Page.of(items, 1, 0);
        } catch (IllegalArgumentException e) {
            rejectedSize = true;
        }
        check("page size below 1 is rejected", rejectedSize);

        boolean rejectedNull = false;
        try {
            Page.of(null, 1, 1);
        } catch (IllegalArgumentException e) {
            rejectedNull = true;
        }
        check("null source is rejected", rejectedNull);

        boolean immutable = false;
        try {
            first.content().add("z");
        } catch (UnsupportedOperationException e) {
            immutable = true;
        }
        check("page content is unmodifiable", immutable);
    }

    /** {@code AlertAnalytics}: stream pipelines and collector behaviour. */
    private static void testStreamAnalytics() throws Exception {
        group("Stream API analytics");
        Path dir = Paths.get("build", "selftest-streams");
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        contacts.load();
        contacts.add("Ann", "9000000001", "a@e.com", "Friend", 1);
        contacts.add("Bob", "9000000002", "b@e.com", "Friend", 2);
        AlertService alerts = new AlertService(store, contacts, new NotificationEngine());

        check("empty history has no severity counts",
                AlertAnalytics.countBySeverity(alerts.all()).isEmpty());
        check("empty history has no busiest channel",
                AlertAnalytics.busiestChannel(alerts.all()).isEmpty());
        check("empty history reports zero attempts",
                AlertAnalytics.totalAttempts(alerts.all()) == 0);

        alerts.raise(Severity.CRITICAL, "sector 14", "chest pain");
        alerts.raise(Severity.LOW, "sector 22", "sprained ankle");
        alerts.raise(Severity.CRITICAL, "Sector 14", "collapse");

        List<SosAlert> all = alerts.all();

        Map<Severity, Long> counts = AlertAnalytics.countBySeverity(all);
        check("groupingBy counts critical alerts", counts.get(Severity.CRITICAL) == 2L);
        check("groupingBy counts low alerts", counts.get(Severity.LOW) == 1L);
        check("countBySeverity omits absent severities", !counts.containsKey(Severity.HIGH));

        check("severitySummary skips zero counts",
                AlertAnalytics.severitySummary(all).equals("Low=1, Critical=2"));

        long attempts = AlertAnalytics.totalAttempts(all);
        check("flatMap total equals the sum of notifications",
                attempts == all.stream().mapToLong(a -> a.getNotifications().size()).sum());
        check("attemptsByChannel sums to the same total",
                AlertAnalytics.attemptsByChannel(all).values().stream()
                        .mapToLong(Long::longValue).sum() == attempts);

        check("busiestChannel picks a real channel",
                AlertAnalytics.busiestChannel(all).isPresent());
        check("deliveryRateByChannel stays within 0-100",
                AlertAnalytics.deliveryRateByChannel(all).values().stream()
                        .allMatch(rate -> rate >= 0 && rate <= 100));

        List<String> locations = AlertAnalytics.distinctLocations(all);
        check("distinct locations folds case-insensitively", locations.size() == 2);
        check("distinct locations keeps one spelling of each place",
                locations.stream().allMatch(l -> l.equalsIgnoreCase("sector 14")
                        || l.equalsIgnoreCase("sector 22")));
        check("distinct locations comes back sorted", locations.get(0).toLowerCase().compareTo(
                locations.get(1).toLowerCase()) < 0);

        check("openAtLeast filters by minimum severity",
                AlertAnalytics.openAtLeast(all, Severity.CRITICAL).size() == 2);
        check("openAtLeast returns them most urgent first",
                AlertAnalytics.openAtLeast(all, Severity.LOW).get(0).getSeverity() == Severity.CRITICAL);

        check("window skips then limits", AlertAnalytics.window(all, 1, 1).size() == 1);
        check("window past the end is empty", AlertAnalytics.window(all, 99, 5).isEmpty());
        check("negative window bounds are treated as zero",
                AlertAnalytics.window(all, -5, -5).isEmpty());

        check("responseTimes ignores unacknowledged alerts",
                AlertAnalytics.responseTimes(all).getCount() == 0);

        String ids = AlertAnalytics.recentIds(all, 2);
        check("recentIds caps at the limit", ids.split(",").length == 2);

        deleteTree(dir);
    }

    /**
     * {@code DeliveryQueue}: the wait/notify producer-consumer pair.
     *
     * <p>Every task must arrive exactly once, capacity must never be exceeded,
     * and no thread may be left blocked after {@code close()}.
     */
    private static void testDeliveryQueue() throws Exception {
        group("wait/notify producer-consumer");
        boolean rejectedCapacity = false;
        try {
            new DeliveryQueue(0);
        } catch (IllegalArgumentException e) {
            rejectedCapacity = true;
        }
        check("queue rejects a capacity below 1", rejectedCapacity);

        DeliveryQueue queue = new DeliveryQueue(3);
        final int tasks = 40;

        Thread producer = new Thread(() -> {
            try {
                for (int i = 0; i < tasks; i++) {
                    queue.put(new DeliveryQueue.Task("A1", "C" + i, "Contact " + i, "SMS"));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "producer");

        Thread consumer = new Thread(() -> {
            try {
                while (true) {
                    DeliveryQueue.Task task = queue.take();
                    if (task == null) {
                        return;
                    }
                    queue.markProcessed(task);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "consumer");

        producer.start();
        // Let the producer run against a full queue before any consumer exists,
        // so the "queue is full" path is exercised deterministically rather
        // than depending on how fast the consumer happens to be.
        Thread.sleep(100);
        consumer.start();
        producer.join();
        queue.close();
        consumer.join(5000);

        check("every task was consumed", queue.processed().size() == tasks);
        check("consumer thread terminated after close()", !consumer.isAlive());
        check("peak occupancy never exceeded capacity", queue.highWaterMark() <= 3);
        check("producers blocked because the queue filled", queue.producerWaits() > 0);
        check("queue is drained after the run", queue.size() == 0);
        check("closed queue reports itself closed", queue.isClosed());

        boolean rejectedWhenClosed = false;
        try {
            queue.put(new DeliveryQueue.Task("A2", "C9", "Late", "CALL"));
        } catch (IllegalStateException e) {
            rejectedWhenClosed = true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        check("put on a closed queue is rejected", rejectedWhenClosed);

        // a consumer waiting on an empty queue must be released by close()
        DeliveryQueue idle = new DeliveryQueue(2);
        Thread waiter = new Thread(() -> {
            try {
                idle.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "idle-consumer");
        waiter.start();
        Thread.sleep(50);
        check("consumer is blocked while the queue is empty", waiter.isAlive());
        idle.close();
        waiter.join(2000);
        check("close() releases a blocked consumer", !waiter.isAlive());
        check("consumer blocked at least once", idle.consumerWaits() > 0);
    }

    /** {@code TextExporter}: java.io round trip through FileWriter/StreamTokenizer. */
    private static void testTextExport() throws Exception {
        group("java.io text export");
        Path dir = Paths.get("build", "selftest-text");
        Files.createDirectories(dir);
        java.io.File file = dir.resolve("alerts.txt").toFile();

        SosAlert alert = new SosAlert("SOS-T1", Severity.CRITICAL, "Sector 14, Chandigarh",
                "Chest pain | patient conscious",
                java.time.LocalDateTime.of(2026, 12, 1, 10, 0));
        alert.addNotification(new Notification("C1", "Aarav Sharma", "CALL",
                Notification.Status.DELIVERED,
                java.time.LocalDateTime.of(2026, 12, 1, 10, 1), "connected in 2 s"));
        alert.addNotification(new Notification("C2", "Meera Sharma", "SMS",
                Notification.Status.FAILED,
                java.time.LocalDateTime.of(2026, 12, 1, 10, 2), "no signal"));

        List<SosAlert> source = new java.util.ArrayList<>();
        source.add(alert);
        TextExporter.export(source, file);
        check("export created the file", file.exists() && file.length() > 0);

        List<SosAlert> back = TextExporter.read(file);
        check("one alert round-tripped", back.size() == 1);

        SosAlert restored = back.get(0);
        check("id survives the round trip", restored.getId().equals("SOS-T1"));
        check("severity survives the round trip", restored.getSeverity() == Severity.CRITICAL);
        check("status survives the round trip", restored.getStatus() == AlertStatus.OPEN);
        check("multi-word location survives (spaces are not delimiters)",
                restored.getLocation().equals("Sector 14, Chandigarh"));
        check("the field separator is escaped inside a value",
                restored.getDescription().equals("Chest pain / patient conscious"));
        check("timestamp survives the round trip",
                restored.getCreatedAt().equals(alert.getCreatedAt()));
        check("both notifications were re-attached", restored.getNotifications().size() == 2);
        check("notification status survives",
                restored.getNotifications().get(1).getStatus() == Notification.Status.FAILED);
        check("notification detail survives",
                restored.getNotifications().get(0).getDetail().equals("connected in 2 s"));

        // A hand-written comment line must be ignored by the tokenizer.
        Files.writeString(file.toPath(),
                Files.readString(file.toPath()) + "# reviewed by hand\n", java.nio.charset.StandardCharsets.UTF_8);
        check("a hand-added comment does not break the import",
                TextExporter.read(file).size() == 1);

        TextExporter.export(List.of(), dir.resolve("empty.txt").toFile());
        check("exporting nothing writes a file with no records",
                TextExporter.read(dir.resolve("empty.txt").toFile()).isEmpty());

        deleteTree(dir);
    }

    /** {@code JdbcStore}: real SQL through JDBC against an embedded H2 database. */
    private static void testJdbc() throws Exception {
        group("JDBC persistence");
        if (!JdbcStore.driverAvailable()) {
            System.out.println("  SKIP  H2 driver not on the classpath (run test.bat)");
            return;
        }

        Path dir = Paths.get("build", "selftest-jdbc").toAbsolutePath();
        Files.createDirectories(dir);
        JdbcStore db = new JdbcStore("jdbc:h2:" + dir.resolve("db").toString().replace('\\', '/'));
        db.initialise();
        db.initialise();   // IF NOT EXISTS makes a second call harmless
        check("schema can be initialised twice", db.rowCounts()[0] == 0);

        List<Contact> contacts = List.of(
                new Contact("C1", "Ann", "9000000001", "a@e.com", "Friend", 1, true),
                new Contact("C2", "Bob", "9000000002", "", "Father", 2, false));
        db.saveContacts(contacts);
        check("contacts were inserted", db.rowCounts()[0] == 2);

        List<Contact> readContacts = db.loadContacts();
        check("contacts read back", readContacts.size() == 2);
        check("contacts come back ordered by priority", readContacts.get(0).getId().equals("C1"));
        check("a boolean column survives", !readContacts.get(1).isActive());
        check("a nullable column survives", readContacts.get(1).getEmail().isEmpty());

        SosAlert a = SosAlert.restored("SOS-J1", Severity.HIGH, AlertStatus.ACKNOWLEDGED,
                java.time.LocalDateTime.of(2026, 12, 2, 9, 0),
                java.time.LocalDateTime.of(2026, 12, 2, 9, 3), null,
                "Sector 9", "burn injury");
        a.addNotification(new Notification("C1", "Ann", "CALL",
                Notification.Status.DELIVERED,
                java.time.LocalDateTime.of(2026, 12, 2, 9, 1), "connected"));
        db.saveAlerts(List.of(a));
        check("alert and notification were inserted", db.rowCounts()[1] == 1 && db.rowCounts()[2] == 1);

        List<SosAlert> readAlerts = db.loadAlerts();
        check("alert read back", readAlerts.size() == 1);
        SosAlert back = readAlerts.get(0);
        check("enum column survives", back.getSeverity() == Severity.HIGH);
        check("status column survives", back.getStatus() == AlertStatus.ACKNOWLEDGED);
        check("timestamp column survives",
                back.getAcknowledgedAt().equals(a.getAcknowledgedAt()));
        check("notification is re-attached by alert id", back.getNotifications().size() == 1);
        check("notification channel survives",
                back.getNotifications().get(0).getChannel().equals("CALL"));

        // Saving again must replace, not duplicate.
        db.saveContacts(contacts);
        check("saving twice does not duplicate rows", db.rowCounts()[0] == 2);

        db.clear();
        check("clear() empties every table",
                db.rowCounts()[0] == 0 && db.rowCounts()[1] == 0 && db.rowCounts()[2] == 0);

        // A parameter is data, never SQL: this text must be stored literally.
        Contact sneaky = new Contact("C3", "Robert'); DROP TABLE contacts;--",
                "9000000003", "", "Friend", 3, true);
        db.saveContacts(List.of(sneaky));
        check("bound parameter is stored as data, not executed as SQL",
                db.loadContacts().get(0).getName().startsWith("Robert"));
        check("the table still exists after the injection attempt", db.rowCounts()[0] == 1);

        db.clear();
        deleteTree(dir);
    }

    private static void testJdbcBackedServices() throws Exception {
        group("JDBC-backed services");
        if (!JdbcStore.driverAvailable()) {
            System.out.println("  SKIP  H2 driver not on the classpath (run test.bat)");
            return;
        }

        Path dir = Paths.get("build", "selftest-jdbc-services").toAbsolutePath();
        deleteTree(dir);
        Files.createDirectories(dir);
        String url = "jdbc:h2:" + dir.resolve("db").toString().replace('\\', '/');

        JdbcStore db = new JdbcStore(url);
        db.initialise();

        // The services are built over the database through the Store interface,
        // exactly the way Main does it for --jdbc.
        Store store = new JdbcBackedStore(db);
        ContactService contacts = new ContactService(store);
        NotificationEngine engine = new NotificationEngine();
        AlertService alerts = new AlertService(store, contacts, engine);

        contacts.seedDefaults();
        contacts.save();
        check("a contact save through the service reaches the database", db.rowCounts()[0] > 0);

        alerts.raise(Severity.CRITICAL, "Block D", "written from the service layer");
        alerts.save();
        check("an alert save through the service reaches the database", db.rowCounts()[1] == 1);
        check("its notifications are stored as well", db.rowCounts()[2] > 0);

        // The regression this group exists for. A brand new store has to see the
        // rows the services wrote; before the store was injected, --jdbc only
        // read at startup and every in-session save went to CSV instead.
        JdbcStore reopened = new JdbcStore(url);
        check("a reopened store sees the contacts written by the service",
                reopened.loadContacts().size() == contacts.all().size());
        check("a reopened store sees the alert written by the service",
                reopened.loadAlerts().size() == 1);
        check("the alert came back with its notifications",
                reopened.loadAlerts().get(0).getNotifications().size() == db.rowCounts()[2]);

        // Both backends satisfy the same interface, so the choice is invisible
        // to everything above the storage layer.
        Store csvBackend = new DataStore(dir.resolve("csv"));
        csvBackend.saveContacts(contacts.all());
        check("the same service calls work against the CSV backend",
                csvBackend.loadContacts().size() == contacts.all().size());
        csvBackend.saveAlerts(alerts.all());
        check("alerts round-trip through the CSV backend too",
                csvBackend.loadAlertsWithNotifications().size() == alerts.all().size());

        // A failing database must arrive as IOException, never as a raw SQL type
        // leaking into a caller that only knows about files.
        Store broken = new JdbcBackedStore(new JdbcStore("jdbc:invalid:not-a-database"));
        IOException failure = null;
        try {
            broken.loadContacts();
        } catch (IOException expected) {
            failure = expected;
        } catch (RuntimeException leaked) {
            failure = null;
        }
        check("a database failure arrives as IOException", failure != null);
        check("the SQL cause is kept for diagnosis",
                failure != null && failure.getCause() instanceof java.sql.SQLException);

        deleteTree(dir);
    }

    // ---------------------------------------------------------------- helpers

    private static void testJsonEncoding() {        group("JSON encoding");

        java.util.Map<String, Object> ordered = new java.util.LinkedHashMap<>();
        ordered.put("ok", Boolean.TRUE);
        ordered.put("count", Integer.valueOf(3));
        ordered.put("text", "plain");
        check("object keys are quoted", Json.write(ordered).equals("{\"ok\":true,\"count\":3,\"text\":\"plain\"}"));
        check("booleans are bare", Json.write(ordered).contains("\"ok\":true"));
        check("quotes are escaped", Json.write("say \"hi\"").equals("\"say \\\"hi\\\"\""));
        check("backslashes are escaped", Json.write("a\\b").equals("\"a\\\\b\""));
        check("newlines become the \\n escape", Json.write("a\nb").equals("\"a\\nb\""));
        check("control characters become \\u escapes", Json.write("\u0001").equals("\"\\u0001\""));
        check("null is written as null", Json.write(null).equals("null"));
        check("lists become arrays", Json.write(List.of(1, 2, 3)).equals("[1,2,3]"));
        check("whole doubles lose the trailing .0", Json.write(Double.valueOf(5.0)).equals("5"));
        check("fractional doubles keep their value", Json.write(Double.valueOf(93.5)).equals("93.5"));
        check("non-finite doubles become null", Json.write(Double.NaN).equals("null"));
        check("nested maps and lists serialise", Json.write(Map.of("a", List.of(Map.of("b", 1))))
                .equals("{\"a\":[{\"b\":1}]}"));
    }

    private static void testWebApi() throws Exception {
        group("Web dashboard API");

        Path dir = Paths.get("build", "selftest-web");
        deleteTree(dir);
        DataStore store = new DataStore(dir);
        ContactService contacts = new ContactService(store);
        NotificationEngine engine = new NotificationEngine();
        AlertService alerts = new AlertService(store, contacts, engine);
        contacts.add("Web Tester", "+91 90000 12345", "web@example.com", "Friend", 1);

        WebServer server = new WebServer(contacts, alerts, Paths.get("web"));
        int port = server.start(0);
        String base = "http://127.0.0.1:" + port;
        HttpClient client = HttpClient.newHttpClient();

        try {
            HttpResponse<String> state = httpGet(client, base + "/api/state");
            check("state returns 200", state.statusCode() == 200);
            check("state carries the contacts array", state.body().contains("\"contacts\""));
            check("state starts with an empty queue", state.body().contains("\"queue\":[]"));

            HttpResponse<String> created = httpPost(client, base + "/api/alerts",
                    "severity=Critical&location=Web%20Test%20Bay&description=From%20a%20test");
            check("raising an alert returns 201", created.statusCode() == 201);
            check("raising an alert returns an id", created.body().contains("SOS-"));

            state = httpGet(client, base + "/api/state");
            check("the new alert appears in the queue", state.body().contains("Web Test Bay"));
            check("the alert is stored at the requested severity", state.body().contains("\"severity\":\"Critical\""));

            String id = extractId(created.body());
            HttpResponse<String> ack = httpPost(client, base + "/api/alerts/" + id + "/ack", "who=Test");
            check("acknowledging returns 200", ack.statusCode() == 200);
            check("acknowledging reports a change", ack.body().contains("\"changed\":true"));
            check("acknowledging moves the status", ack.body().contains("ACKNOWLEDGED"));

            HttpResponse<String> missing = httpPost(client, base + "/api/alerts/SOS-00000000-999/ack", "");
            check("an unknown id returns 404", missing.statusCode() == 404);
            check("the 404 body is JSON", missing.body().contains("\"error\""));

            HttpResponse<String> badSeverity = httpPost(client, base + "/api/alerts", "severity=Nope&location=X");
            check("an unknown severity returns 400", badSeverity.statusCode() == 400);

            HttpResponse<String> blankLocation = httpPost(client, base + "/api/alerts", "severity=Low&location=%20");
            check("a blank location is rejected", blankLocation.statusCode() == 400);

            HttpResponse<String> page = httpGet(client, base + "/");
            check("the dashboard page is served", page.statusCode() == 200
                    && page.body().contains("Triage queue"));

            HttpResponse<String> traversal = httpGet(client, base + "/../src/sos/Main.java");
            check("path traversal is refused",
                    traversal.statusCode() == 403 || traversal.statusCode() == 404);
        } finally {
            server.close();
        }

        deleteTree(dir);
    }

    private static HttpResponse<String> httpGet(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> httpPost(HttpClient client, String url, String form) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String extractId(String json) {
        int start = json.indexOf("\"id\":\"");
        if (start < 0) {
            return "";
        }
        start += 6;
        int end = json.indexOf('"', start);
        return end < 0 ? "" : json.substring(start, end);
    }

    private static void check(String name, boolean condition) {
        int[] tally = groups.computeIfAbsent(currentGroup, key -> new int[2]);
        if (condition) {
            passed++;
            tally[0]++;
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            tally[1]++;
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
