package sos.notify;

import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;

/**
 * A delivery channel. Each implementation knows how to turn one contact into
 * one delivery attempt for its channel.
 *
 * This is the abstraction the notification engine codes against: adding a
 * fourth channel (say PUSH) means adding one class and one entry to
 * {@link Channels}, with no change to the engine's dispatch loop.
 */
public interface Notifier {

    /** The channel name this notifier handles, e.g. "CALL". */
    String channel();

    /** Performs one simulated delivery attempt and returns the record of it. */
    Notification deliver(Contact contact, Severity severity);
}
