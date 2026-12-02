package sos.notify;

import sos.model.SosAlert;

import java.util.concurrent.PriorityBlockingQueue;

/**
 * A background watcher for overdue alerts, run on a daemon thread.
 *
 * Daemon because it is housekeeping: if the operator closes the console this
 * thread must not keep the JVM alive. It polls the alert source on an interval
 * and prints anything that has passed its severity's response window.
 */
public class OverdueWatcher implements Runnable {

    /** Where the watcher gets its work from, so it is testable without a UI. */
    public interface AlertSource {
        java.util.List<SosAlert> snapshot();
    }

    private final AlertSource source;
    private final long intervalMillis;
    private final PriorityBlockingQueue<SosAlert> flagged = new PriorityBlockingQueue<>();
    private volatile boolean running = true;
    private int pollCount;

    public OverdueWatcher(AlertSource source, long intervalMillis) {
        this.source = source;
        this.intervalMillis = intervalMillis;
    }

    @Override
    public void run() {
        while (running) {
            try {
                Thread.sleep(intervalMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            pollOnce();
        }
    }

    /** One polling pass. Separated so tests can drive it without sleeping. */
    public int pollOnce() {
        pollCount++;
        int added = 0;
        for (SosAlert alert : source.snapshot()) {
            if (alert.isOverdue() && !flagged.contains(alert)) {
                flagged.offer(alert);
                added++;
            }
        }
        return added;
    }

    /** Alerts the watcher has seen become overdue, most urgent first. */
    public PriorityBlockingQueue<SosAlert> flagged() {
        return flagged;
    }

    public int pollCount() {
        return pollCount;
    }

    public void stop() {
        running = false;
    }

    public boolean isRunning() {
        return running;
    }
}
