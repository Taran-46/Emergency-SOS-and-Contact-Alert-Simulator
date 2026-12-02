package sos.notify;

import sos.model.Contact;

import java.util.Random;

/** Simulated email through a mail relay. */
public class EmailNotifier extends AbstractNotifier {

    public EmailNotifier(Random random) {
        super(random);
    }

    @Override
    public String channel() {
        return Channels.EMAIL;
    }

    @Override
    protected String successDetail(Contact contact) {
        return "Mail queued to " + contact.getEmail();
    }

    @Override
    protected String failureDetail(Contact contact) {
        return "Mailbox rejected " + contact.getEmail();
    }

    @Override
    protected double baseFailureRate() {
        // Mail is the most reliable channel.
        return 0.05;
    }
}
