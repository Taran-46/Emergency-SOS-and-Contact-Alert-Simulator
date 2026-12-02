package sos.notify;

import sos.exception.NoActiveContactsException;
import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Simulates outbound notifications. There is no real telephony here: each
 * contact is "dialled" on the channels their severity entitles them to, with a
 * realistic failure rate so the demo shows retries and partial failures.
 *
 * The delivery itself is polymorphic: the engine holds a map of
 * {@link Notifier} implementations and asks each one to deliver, so there is no
 * switch over channel types anywhere in the delivery path.
 *
 * This class is also the project's concurrency demonstration. Dispatch runs one
 * worker thread per contact, all writing into a shared {@link DeliveryLog}.
 * That shared log is deliberately unsafe when {@code synchronized} is off, which
 * is what {@code --race} demonstrates.
 */
public class NotificationEngine {

    private static final int MAX_CONTACTS_PER_ALERT = 12;

    private final Map<String, Notifier> notifiers = new LinkedHashMap<>();
    private final Random random;
    private final DeliveryLog log;

    public NotificationEngine() {
        this(new Random(), new DeliveryLog());
    }

    public NotificationEngine(Random random, DeliveryLog log) {
        this.random = random;
        this.log = log;
        register(new CallNotifier(random));
        register(new SmsNotifier(random));
        register(new EmailNotifier(random));
    }

    /** Registers a channel. Adding a channel is one call, no engine change. */
    public final void register(Notifier notifier) {
        notifiers.put(notifier.channel(), notifier);
    }

    public List<Notifier> registered() {
        return new ArrayList<>(notifiers.values());
    }

    public DeliveryLog log() {
        return log;
    }

    /**
     * Notifies eligible contacts and returns every attempt made.
     *
     * Each contact is handled on its own thread so a slow channel for one
     * person does not delay the rest; the calling thread then joins them all
     * before returning, so the result is complete and deterministic in content
     * (only the order within the log varies).
     */
    public List<Notification> dispatch(List<Contact> contacts, Severity severity)
            throws NoActiveContactsException, InterruptedException {

        List<Contact> active = new ArrayList<>();
        for (Contact contact : contacts) {
            if (contact.isActive()) {
                active.add(contact);
            }
        }
        active.sort(null);

        if (active.isEmpty()) {
            throw new NoActiveContactsException(
                    "Cannot dispatch a " + severity + " alert: no active emergency contacts are registered");
        }
        if (active.size() > MAX_CONTACTS_PER_ALERT) {
            active = new ArrayList<>(active.subList(0, MAX_CONTACTS_PER_ALERT));
        }

        List<DeliveryTask> tasks = new ArrayList<>();
        for (Contact contact : active) {
            DeliveryTask task = new DeliveryTask(contact, severity);
            tasks.add(task);
            task.start();
        }

        // Wait for every worker before reading results. Without this the caller
        // could read the log while a thread is still appending to it.
        for (DeliveryTask task : tasks) {
            task.join();
        }

        List<Notification> attempts = new ArrayList<>();
        for (DeliveryTask task : tasks) {
            attempts.addAll(task.results());
        }
        return attempts;
    }

    /**
     * Which channels a severity uses for a given contact. A contact with no
     * phone number falls back to email rather than being silently skipped.
     */
    public List<String> channelsFor(Severity severity, Contact contact) {
        List<String> channels = new ArrayList<>();
        switch (severity) {
            case CRITICAL:
                if (contact.hasPhone()) {
                    channels.add(Channels.CALL);
                    channels.add(Channels.SMS);
                }
                if (contact.hasEmail()) {
                    channels.add(Channels.EMAIL);
                }
                break;
            case HIGH:
                if (contact.hasPhone()) {
                    channels.add(Channels.CALL);
                    channels.add(Channels.SMS);
                } else if (contact.hasEmail()) {
                    channels.add(Channels.EMAIL);
                }
                break;
            case MEDIUM:
                if (contact.hasPhone()) {
                    channels.add(Channels.SMS);
                }
                if (contact.hasEmail()) {
                    channels.add(Channels.EMAIL);
                }
                break;
            default:
                if (contact.hasPhone()) {
                    channels.add(Channels.SMS);
                } else if (contact.hasEmail()) {
                    channels.add(Channels.EMAIL);
                }
                break;
        }
        return channels;
    }

    /**
     * One worker thread: delivers every channel for one contact, then records
     * the whole batch into the shared log in a single atomic step.
     *
     * Deliberately a named class rather than a lambda, so the thread work is
     * visible in the project structure and can be traced during a demo.
     */
    private final class DeliveryTask extends Thread {

        private final Contact contact;
        private final Severity severity;
        private final List<Notification> results = new ArrayList<>();

        DeliveryTask(Contact contact, Severity severity) {
            super("deliver-" + contact.getId());
            this.contact = contact;
            this.severity = severity;
            setDaemon(false);
        }

        @Override
        public void run() {
            for (String channel : channelsFor(severity, contact)) {
                Notifier notifier = notifiers.get(channel);
                if (notifier == null) {
                    continue;
                }
                // Simulated network latency, so the threads actually overlap.
                try {
                    Thread.sleep(15);
                } catch (InterruptedException e) {
                    // Someone asked us to stop: finish early but keep what we have.
                    Thread.currentThread().interrupt();
                    return;
                }
                results.add(notifier.deliver(contact, severity));
            }
            log.recordBatch(contact.getName(), results);
        }

        List<Notification> results() {
            return results;
        }
    }
}
