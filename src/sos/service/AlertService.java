package sos.service;

import sos.exception.AlertNotFoundException;
import sos.exception.NoActiveContactsException;
import sos.model.AlertStatus;
import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;
import sos.notify.DeliveryMatrix;
import sos.notify.DeliveryLog;
import sos.notify.NotificationEngine;
import sos.storage.DataStore;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;

/**
 * Creates, prioritises and tracks SOS alerts.
 *
 * Three collections carry the weight here:
 *
 *   PriorityQueue<SosAlert>  the dispatch queue - a binary heap, so adding an
 *                            alert and taking the most urgent one are both
 *                            O(log n) instead of re-sorting a list each time.
 *   HashMap<String,SosAlert> an index by id, so looking up an alert is O(1)
 *                            instead of scanning the history.
 *   TreeMap<Severity,Integer> the severity tally, ordered by urgency because a
 *                            Comparator is supplied at construction, so the
 *                            statistics screen never has to sort.
 *
 * The heap only guarantees that its head is the smallest element - it is not
 * internally sorted. Because severity is mutable, an alert that is escalated
 * while queued would leave the heap ordering stale, so the queue is rebuilt
 * after every mutation. That trade-off is deliberate and documented below.
 */
public class AlertService {

    private static final DateTimeFormatter ID_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd");

    /**
     * Triage order: nobody has responded yet (OPEN) before someone is on it
     * (ACKNOWLEDGED); within a status the most severe wins, then the oldest.
     * PriorityQueue treats the *smallest* element as the head, so "most urgent"
     * must compare as smaller.
     */
    private static final Comparator<SosAlert> TRIAGE = new Comparator<SosAlert>() {
        @Override
        public int compare(SosAlert a, SosAlert b) {
            int byStatus = Integer.compare(statusRank(a), statusRank(b));
            if (byStatus != 0) {
                return byStatus;
            }
            int bySeverity = Integer.compare(b.getSeverity().getLevel(), a.getSeverity().getLevel());
            if (bySeverity != 0) {
                return bySeverity;
            }
            return a.getCreatedAt().compareTo(b.getCreatedAt());
        }

        private int statusRank(SosAlert alert) {
            return alert.getStatus() == AlertStatus.OPEN ? 0 : 1;
        }
    };

    /** Most urgent severity first, for the statistics tree. */
    private static final Comparator<Severity> URGENCY_ORDER =
            Comparator.comparingInt(Severity::getLevel).reversed();

    private final DataStore store;
    private final ContactService contacts;
    private final NotificationEngine engine;

    private final List<SosAlert> history = new ArrayList<>();
    private final Map<String, SosAlert> index = new HashMap<>();
    private PriorityQueue<SosAlert> dispatchQueue = new PriorityQueue<>(TRIAGE);
    private int daySequence = 1;

    public AlertService(DataStore store, ContactService contacts, NotificationEngine engine) {
        this.store = store;
        this.contacts = contacts;
        this.engine = engine;
    }

    public void load() throws IOException {
        history.clear();
        index.clear();
        history.addAll(store.loadAlertsWithNotifications());
        history.sort(Comparator.comparing(SosAlert::getCreatedAt).reversed());
        for (SosAlert alert : history) {
            index.put(alert.getId().toUpperCase(), alert);
        }
        rebuildQueue();
        daySequence = history.size() + 1;
    }

    public void save() throws IOException {
        store.saveAlerts(history);
    }

    // --------------------------------------------------------------- create

    /** Raises an alert, notifies contacts and returns it. */
    public SosAlert raise(Severity severity, String location, String description) {
        SosAlert alert = new SosAlert(nextId(), severity, location, description, LocalDateTime.now());

        alert.addEvent("Dispatching " + severity + " alert to " + contacts.countActive() + " contact(s)");
        try {
            List<Notification> attempts = engine.dispatch(contacts.active(), severity);
            for (Notification attempt : attempts) {
                alert.addNotification(attempt);
            }
            alert.addEvent("Notification round finished: " + deliveredOf(attempts)
                    + "/" + attempts.size() + " delivered");
        } catch (NoActiveContactsException e) {
            // Checked and expected: the alert still exists, it just went nowhere.
            alert.addEvent("No active emergency contacts - notification skipped");
        } catch (InterruptedException e) {
            // Someone shut the console down mid-dispatch.
            Thread.currentThread().interrupt();
            alert.addEvent("Dispatch interrupted before completion");
        }

        history.add(0, alert);
        index.put(alert.getId().toUpperCase(), alert);
        enqueue(alert);
        return alert;
    }

    private static long deliveredOf(List<Notification> attempts) {
        long delivered = 0;
        for (Notification n : attempts) {
            if (n.isDelivered()) {
                delivered++;
            }
        }
        return delivered;
    }

    private String nextId() {
        return "SOS-" + LocalDateTime.now().format(ID_STAMP) + "-" + String.format("%03d", daySequence++);
    }

    // ------------------------------------------------------------ queue ops

    private void enqueue(SosAlert alert) {
        dispatchQueue.offer(alert);
    }

    /**
     * Rebuilds the heap from history.
     *
     * Needed because severity and status are mutable: changing an alert that is
     * already inside a heap breaks the heap invariant, and there is no rule
     * against mutating a key. Rebuilding is O(n log n) and only happens on a
     * mutation, which is rare compared with reads.
     */
    private void rebuildQueue() {
        dispatchQueue = new PriorityQueue<>(TRIAGE);
        for (SosAlert alert : history) {
            if (alert.isOpen()) {
                dispatchQueue.offer(alert);
            }
        }
    }

    /** The alert that should be handled next, most urgent first. O(1). */
    public SosAlert peekNext() {
        return dispatchQueue.peek();
    }

    /** Removes and returns the next alert from the dispatch queue. O(log n). */
    public SosAlert popNext() {
        return dispatchQueue.poll();
    }

    /** Queue contents as a list, most urgent first (drains a copy, not the queue). */
    public List<SosAlert> queueSnapshot() {
        PriorityQueue<SosAlert> copy = new PriorityQueue<>(dispatchQueue);
        List<SosAlert> ordered = new ArrayList<>();
        while (!copy.isEmpty()) {
            ordered.add(copy.poll());
        }
        return ordered;
    }

    public void refreshQueue() {
        rebuildQueue();
    }

    public int queueSize() {
        return dispatchQueue.size();
    }

    // ------------------------------------------------------------- lookups

    public List<SosAlert> all() {
        return Collections.unmodifiableList(new ArrayList<>(history));
    }

    /** O(1) lookup through the index. */
    public SosAlert byId(String id) {
        if (id == null) {
            throw new AlertNotFoundException("null");
        }
        SosAlert found = index.get(id.toUpperCase());
        if (found == null) {
            // also try a case-insensitive scan of the raw ids
            for (SosAlert alert : history) {
                if (alert.getId().equalsIgnoreCase(id)) {
                    return alert;
                }
            }
            throw new AlertNotFoundException(id);
        }
        return found;
    }

    public boolean exists(String id) {
        try {
            byId(id);
            return true;
        } catch (AlertNotFoundException e) {
            return false;
        }
    }

    public List<SosAlert> open() {
        return sortedByTriage(history, true);
    }

    public List<SosAlert> critical() {
        List<SosAlert> result = new ArrayList<>();
        for (SosAlert alert : history) {
            if (alert.isOpen() && alert.getSeverity().isCritical()) {
                result.add(alert);
            }
        }
        result.sort(TRIAGE);
        return result;
    }

    public List<SosAlert> overdue() {
        List<SosAlert> result = new ArrayList<>();
        for (SosAlert alert : history) {
            if (alert.isOverdue()) {
                result.add(alert);
            }
        }
        result.sort(TRIAGE);
        return result;
    }

    public List<SosAlert> filterByStatus(AlertStatus status) {
        List<SosAlert> result = new ArrayList<>();
        for (SosAlert alert : history) {
            if (alert.getStatus() == status) {
                result.add(alert);
            }
        }
        result.sort(TRIAGE);
        return result;
    }

    public List<SosAlert> filterBySeverity(Severity severity) {
        List<SosAlert> result = new ArrayList<>();
        for (SosAlert alert : history) {
            if (alert.getSeverity() == severity) {
                result.add(alert);
            }
        }
        result.sort(TRIAGE);
        return result;
    }

    private static List<SosAlert> sortedByTriage(List<SosAlert> source, boolean openOnly) {
        List<SosAlert> result = new ArrayList<>();
        for (SosAlert alert : source) {
            if (!openOnly || alert.isOpen()) {
                result.add(alert);
            }
        }
        result.sort(TRIAGE);
        return result;
    }

    // ------------------------------------------------------------ mutations

    public void acknowledge(SosAlert alert, String who) {
        alert.acknowledge(who);
        rebuildQueue();
    }

    /** Escalates one step. Returns false when the alert is already CRITICAL. */
    public boolean escalate(SosAlert alert) {
        boolean changed = alert.escalate();
        rebuildQueue();
        return changed;
    }

    public void resolve(SosAlert alert, String note) {
        alert.resolve(note);
        rebuildQueue();
    }

    /** Re-runs notification for an open alert, e.g. after escalation. */
    public int resend(SosAlert alert) {
        List<Contact> targets = contacts.active();
        if (targets.isEmpty()) {
            alert.addEvent("Resend skipped - no active contacts");
            return 0;
        }
        try {
            List<Notification> attempts = engine.dispatch(targets, alert.getSeverity());
            for (Notification attempt : attempts) {
                alert.addNotification(attempt);
            }
            alert.addEvent("Reminder round: " + deliveredOf(attempts) + "/" + attempts.size() + " delivered");
            return attempts.size();
        } catch (NoActiveContactsException e) {
            alert.addEvent("Resend skipped - no active contacts");
            return 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            alert.addEvent("Reminder round interrupted");
            return 0;
        }
    }

    // ----------------------------------------------------------- statistics

    /** Immutable tally of the whole history. */
    public static class Stats {

        private final int total;
        private final int open;
        private final int acknowledged;
        private final int resolved;
        private final int criticalOpen;
        private final int overdue;
        private final double deliveryRate;
        private final double avgResponseMinutes;

        public Stats(int total, int open, int acknowledged, int resolved,
                     int criticalOpen, int overdue,
                     double deliveryRate, double avgResponseMinutes) {
            this.total = total;
            this.open = open;
            this.acknowledged = acknowledged;
            this.resolved = resolved;
            this.criticalOpen = criticalOpen;
            this.overdue = overdue;
            this.deliveryRate = deliveryRate;
            this.avgResponseMinutes = avgResponseMinutes;
        }

        public int total() {
            return total;
        }

        public int open() {
            return open;
        }

        public int acknowledged() {
            return acknowledged;
        }

        public int resolved() {
            return resolved;
        }

        public int criticalOpen() {
            return criticalOpen;
        }

        public int overdue() {
            return overdue;
        }

        public double deliveryRate() {
            return deliveryRate;
        }

        public double avgResponseMinutes() {
            return avgResponseMinutes;
        }
    }

    public Stats stats() {
        int open = 0;
        int acknowledged = 0;
        int resolved = 0;
        int criticalOpen = 0;
        int overdue = 0;
        long attempts = 0;
        long delivered = 0;
        long responseSum = 0;
        long responseCount = 0;

        for (SosAlert alert : history) {
            switch (alert.getStatus()) {
                case OPEN:
                    open++;
                    break;
                case ACKNOWLEDGED:
                    acknowledged++;
                    break;
                case RESOLVED:
                    resolved++;
                    break;
                default:
                    break;
            }
            if (alert.isOpen() && alert.getSeverity().isCritical()) {
                criticalOpen++;
            }
            if (alert.isOverdue()) {
                overdue++;
            }
            for (Notification n : alert.getNotifications()) {
                attempts++;
                if (n.isDelivered()) {
                    delivered++;
                }
            }
            Long response = alert.getResponseMinutes();
            if (response != null) {
                responseSum += response.longValue();
                responseCount++;
            }
        }
        double rate = attempts == 0 ? 0 : (delivered * 100.0) / attempts;
        double avgResponse = responseCount == 0 ? 0 : (double) responseSum / responseCount;
        return new Stats(history.size(), open, acknowledged, resolved,
                criticalOpen, overdue, rate, avgResponse);
    }

    /**
     * Severity tally in a TreeMap ordered by urgency, so iteration order is
     * already correct and the UI does no sorting of its own.
     */
    public Map<Severity, Integer> severityBreakdown() {
        Map<Severity, Integer> counts = new TreeMap<>(URGENCY_ORDER);
        for (Severity severity : Severity.values()) {
            counts.put(severity, Integer.valueOf(0));
        }
        for (SosAlert alert : history) {
            counts.put(alert.getSeverity(), Integer.valueOf(counts.get(alert.getSeverity()).intValue() + 1));
        }
        return counts;
    }

    /** The severity-by-channel delivery grid used by the dashboard. */
    public DeliveryMatrix deliveryMatrix() {
        DeliveryMatrix matrix = new DeliveryMatrix();
        for (SosAlert alert : history) {
            matrix.recordAll(alert.getSeverity(), alert.getNotifications());
        }
        return matrix;
    }

    /** Channel totals taken from the delivery matrix, not recounted. */
    public Map<String, Long> channelTotals() {
        return deliveryMatrix().channelTotals();
    }

    /** Exposes the shared delivery log for the concurrency demo. */
    public DeliveryLog deliveryLog() {
        return engine.log();
    }
}
