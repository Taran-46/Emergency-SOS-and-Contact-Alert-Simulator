package sos.notify;

import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;

import java.time.LocalDateTime;
import java.util.Random;

/**
 * Shared delivery logic for every channel, via the template-method pattern.
 *
 * {@link #deliver} is final and fixes the sequence: decide success, build a
 * channel-specific message, produce the record. Subclasses supply only what is
 * genuinely channel-specific through three abstract hooks, so the failure
 * policy can never drift between channels.
 *
 * This also gives the project a concrete use of both abstraction (this class
 * cannot be instantiated) and inheritance (three subclasses, one of which is
 * an override of a hook rather than a full rewrite).
 */
public abstract class AbstractNotifier implements Notifier {

    protected final Random random;

    protected AbstractNotifier(Random random) {
        this.random = random;
    }

    @Override
    public final Notification deliver(Contact contact, Severity severity) {
        boolean delivered = random.nextDouble() >= failureRate(severity);
        String detail = delivered ? successDetail(contact) : failureDetail(contact);
        return new Notification(
                contact.getId(),
                contact.getName(),
                channel(),
                delivered ? Notification.Status.DELIVERED : Notification.Status.FAILED,
                LocalDateTime.now(),
                detail);
    }

    /** Message recorded when the attempt reached the contact. */
    protected abstract String successDetail(Contact contact);

    /** Message recorded when the attempt did not reach the contact. */
    protected abstract String failureDetail(Contact contact);

    /** Baseline chance of failure for this channel, before severity adjust. */
    protected abstract double baseFailureRate();

    /**
     * A critical alert retries harder, so its failure chance is halved.
     * Subclasses may override, but the default is right for all three
     * current channels.
     */
    protected double failureRate(Severity severity) {
        return severity == Severity.CRITICAL ? baseFailureRate() * 0.5 : baseFailureRate();
    }

    /** Hides all but the last four digits so demo output is not real data. */
    protected static String mask(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (value.length() <= 4) {
            return value;
        }
        StringBuilder masked = new StringBuilder();
        for (int i = 0; i < value.length() - 4; i++) {
            masked.append('*');
        }
        masked.append(value.substring(value.length() - 4));
        return masked.toString();
    }
}
