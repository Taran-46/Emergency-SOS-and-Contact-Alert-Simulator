package sos.notify;

/**
 * Shared, mutable counter of delivery attempts, used to demonstrate a race
 * condition and its fix.
 *
 * With {@code synchronize = true} every increment happens under a lock and the
 * final total is always correct. With {@code synchronize = false} the
 * read-modify-write on {@code delivered} can interleave between threads, so the
 * total can come out lower than the number of attempts actually made.
 *
 * The count is stored in a {@code long[]} of length one so the increment is a
 * genuine shared-memory read-modify-write on a heap object rather than a local
 * copy. The misleading counter also lives in that array, which keeps the two
 * values visibly independent during a demo.
 */
public class DeliveryLog {

    private final boolean synchronize;

    /** counters[0] = attempts, counters[1] = delivered. */
    private final long[] counters = new long[2];

    public DeliveryLog() {
        this(true);
    }

    public DeliveryLog(boolean synchronize) {
        this.synchronize = synchronize;
    }

    /**
     * Records one batch of deliveries from one thread.
     * The unsynchronised branch is the bug; the synchronised branch is the fix.
     */
    public void recordBatch(String contactName, java.util.List<sos.model.Notification> batch) {
        if (synchronize) {
            synchronized (this) {
                record(batch);
            }
        } else {
            record(batch);
        }
    }

    private void record(java.util.List<sos.model.Notification> batch) {
        for (int i = 0; i < batch.size(); i++) {
            // deliberate read-modify-write, not an atomic increment
            counters[0] = counters[0] + 1;
            if (batch.get(i).isDelivered()) {
                counters[1] = counters[1] + 1;
            }
            // widen the window in which a race can occur
            Thread.yield();
        }
    }

    public long attempts() {
        return counters[0];
    }

    public long delivered() {
        return counters[1];
    }

    public boolean isSynchronized() {
        return synchronize;
    }

    public void reset() {
        synchronized (this) {
            counters[0] = 0;
            counters[1] = 0;
        }
    }

    public String describe() {
        return "attempts=" + attempts() + " delivered=" + delivered()
                + (synchronize ? " (synchronized)" : " (UNSYNCHRONIZED - may undercount)");
    }
}
