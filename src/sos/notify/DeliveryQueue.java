package sos.notify;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * A bounded queue connecting producers and consumers, built on
 * {@code wait()} / {@code notifyAll()} and an intrinsic lock.
 *
 * <p>This is the project's demonstration of inter-thread communication. It is
 * deliberately implemented with only a monitor and no {@code java.util.concurrent}
 * types, because the point is to show what the concurrent collections are doing
 * underneath.
 *
 * <h2>The guarded block</h2>
 * Every wait follows the same three-part shape, and dropping any part breaks it:
 * <ol>
 *   <li><b>Hold the lock</b> — {@code synchronized (lock)}. You cannot wait
 *       without owning the monitor.</li>
 *   <li><b>Re-check the condition in a loop</b> — {@code while (full)}. A waiting
 *       thread can be woken by a notification that was not meant for it
 *       (a <em>spurious wakeup</em>), so the condition must be re-tested after
 *       waking rather than assumed. Because {@code notifyAll()} wakes every
 *       waiter, several producers may race for the single free slot, and only
 *       the one that re-checks and still finds room may proceed.</li>
 *   <li><b>Wait inside the loop</b> — {@code wait()} releases the lock while
 *       blocked and reacquires it before returning.</li>
 * </ol>
 *
 * <p>{@code notifyAll()} is used in preference to {@code notify()} because the
 * queue has both producers and consumers waiting on the same monitor. A single
 * {@code notify()} might wake another producer when a consumer was needed,
 * which is a classic deadlock; waking everyone and letting each re-check its own
 * condition is correct, at the cost of a few extra wakeups.
 *
 * <p>The deque holding the messages is an {@link ArrayDeque}, chosen over
 * {@code LinkedList} because it is a resizable array with no per-node
 * allocation and constant-time operations at both ends.
 */
public class DeliveryQueue {

    /** Work item: one contact to notify for one alert. */
    public static final class Task {

        private final String alertId;
        private final String contactId;
        private final String contactName;
        private final String channel;

        public Task(String alertId, String contactId, String contactName, String channel) {
            this.alertId = alertId;
            this.contactId = contactId;
            this.contactName = contactName;
            this.channel = channel;
        }

        public String getAlertId() {
            return alertId;
        }

        public String getContactId() {
            return contactId;
        }

        public String getContactName() {
            return contactName;
        }

        public String getChannel() {
            return channel;
        }

        @Override
        public String toString() {
            return channel + " -> " + contactName + " (alert " + alertId + ")";
        }
    }

    private final Object lock = new Object();
    private final Deque<Task> items = new ArrayDeque<>();
    private final int capacity;
    private final List<Task> processed = new ArrayList<>();

    private boolean closed;
    private int highWaterMark;
    private int producerWaits;
    private int consumerWaits;

    /**
     * @param capacity maximum number of queued tasks before producers block
     * @throws IllegalArgumentException if capacity is below 1
     */
    public DeliveryQueue(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1, got: " + capacity);
        }
        this.capacity = capacity;
    }

    /**
     * Adds a task, blocking while the queue is full.
     *
     * <p>Blocks in a {@code while} loop, not an {@code if}: on waking, the room
     * that existed when the notification was sent may already have been taken by
     * another producer.
     */
    public void put(Task task) throws InterruptedException {
        if (task == null) {
            throw new IllegalArgumentException("cannot queue a null task");
        }
        synchronized (lock) {
            while (items.size() >= capacity && !closed) {
                producerWaits++;
                lock.wait();
            }
            if (closed) {
                throw new IllegalStateException("queue is closed");
            }
            items.addLast(task);
            if (items.size() > highWaterMark) {
                highWaterMark = items.size();
            }
            // A consumer may be waiting for exactly this item.
            lock.notifyAll();
        }
    }

    /**
     * Takes the next task, blocking while the queue is empty.
     *
     * @return the next task, or {@code null} when the queue is closed and drained
     */
    public Task take() throws InterruptedException {
        synchronized (lock) {
            while (items.isEmpty() && !closed) {
                consumerWaits++;
                lock.wait();
            }
            if (items.isEmpty()) {
                return null;   // closed and drained: tell the consumer to stop
            }
            Task task = items.removeFirst();
            // A producer may be waiting for this free slot.
            lock.notifyAll();
            return task;
        }
    }

    /**
     * Closes the queue and wakes every waiter, so no thread is left blocked
     * forever. Consumers drain whatever is left, then receive {@code null}.
     */
    public void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
    }

    public boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    public int size() {
        synchronized (lock) {
            return items.size();
        }
    }

    public int capacity() {
        return capacity;
    }

    /** Largest number of items ever held at once — the observed peak occupancy. */
    public int highWaterMark() {
        synchronized (lock) {
            return highWaterMark;
        }
    }

    /** How many times a producer had to block because the queue was full. */
    public int producerWaits() {
        synchronized (lock) {
            return producerWaits;
        }
    }

    /** How many times a consumer had to block because the queue was empty. */
    public int consumerWaits() {
        synchronized (lock) {
            return consumerWaits;
        }
    }

    /** Records a consumed task. Called by the consumer after handling it. */
    public void markProcessed(Task task) {
        synchronized (lock) {
            processed.add(task);
        }
    }

    /** Snapshot of everything consumed so far. */
    public List<Task> processed() {
        synchronized (lock) {
            return new ArrayList<>(processed);
        }
    }
}
