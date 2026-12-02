package sos;

import sos.notify.DeliveryLog;
import sos.ui.Renderer;
import sos.util.Style;

/**
 * Concurrency demonstration: shows a race condition, then shows the fix.
 *
 * Ten threads each record 2000 deliveries into the same shared log. With
 * synchronization off, the read-modify-write on the shared counter can
 * interleave and the total comes out short of 20000. With it on, the total is
 * always exact. Run with {@code java -cp out sos.Main --race}.
 */
public final class RaceDemo {

    private static final int THREADS = 10;
    private static final int DELIVERIES_PER_THREAD = 2000;

    private RaceDemo() {
    }

    public static void run() {
        Renderer out = new Renderer();
        out.header("Concurrency demo - race condition and the fix");
        out.note(THREADS + " threads x " + DELIVERIES_PER_THREAD
                + " deliveries = " + (THREADS * DELIVERIES_PER_THREAD) + " expected attempts.");

        out.section("Run 1: no synchronization (the bug)");
        long brokenTotal = hammer(false);
        out.warn("Counted " + brokenTotal + " of " + (THREADS * DELIVERIES_PER_THREAD)
                + " - lost " + ((THREADS * DELIVERIES_PER_THREAD) - brokenTotal) + " updates");
        out.note("Each thread did read-modify-write on the same field with no lock,");
        out.note("so updates overwrote each other. This is a lost-update race.");

        out.section("Run 2: synchronized block (the fix)");
        long fixedTotal = hammer(true);
        if (fixedTotal == (long) THREADS * DELIVERIES_PER_THREAD) {
            out.info("Counted " + fixedTotal + " of " + (THREADS * DELIVERIES_PER_THREAD) + " - exact");
        } else {
            out.warn("Counted " + fixedTotal + " (unexpected on this JVM)");
        }
        out.note("The counter is now only touched inside synchronized(this),");
        out.note("so only one thread at a time can read-modify-write it.");

        out.section("What to say about it");
        out.note("A race condition needs three things: shared mutable state,");
        out.note("concurrent access, and a non-atomic operation.");
        out.note("Here the shared state is the counter, the operation is i = i + 1,");
        out.note("and synchronized gives mutual exclusion over the critical section.");
        out.note(Style.dim("Note: synchronized guarantees atomicity AND visibility,"));
        out.note(Style.dim("because the monitor is released with a happens-before edge."));
    }

    /** Runs the workload and returns the recorded attempt count. */
    private static long hammer(boolean synchronize) {
        DeliveryLog log = new DeliveryLog(synchronize);
        Thread[] workers = new Thread[THREADS];

        for (int i = 0; i < THREADS; i++) {
            workers[i] = new Thread(new Worker(log), "worker-" + i);
        }
        for (Thread worker : workers) {
            worker.start();
        }
        for (Thread worker : workers) {
            try {
                worker.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return log.attempts();
            }
        }
        return log.attempts();
    }

    /** One worker: pushes a fixed number of deliveries through the shared log. */
    private static final class Worker implements Runnable {

        private final DeliveryLog log;

        Worker(DeliveryLog log) {
            this.log = log;
        }

        @Override
        public void run() {
            java.util.List<sos.model.Notification> batch = new java.util.ArrayList<>();
            for (int i = 0; i < DELIVERIES_PER_THREAD; i++) {
                batch.add(new sos.model.Notification("C0", "worker", "SMS",
                        sos.model.Notification.Status.DELIVERED, null, "race demo"));
            }
            log.recordBatch(Thread.currentThread().getName(), batch);
        }
    }
}
