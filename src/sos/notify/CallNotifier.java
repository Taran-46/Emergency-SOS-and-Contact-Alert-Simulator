package sos.notify;

import sos.model.Contact;

import java.util.Random;

/** Simulated voice call: a phone rings and a recorded message plays. */
public class CallNotifier extends AbstractNotifier {

    public CallNotifier(Random random) {
        super(random);
    }

    @Override
    public String channel() {
        return Channels.CALL;
    }

    @Override
    protected String successDetail(Contact contact) {
        return "Ringing " + mask(contact.getPhone()) + " - voice message played";
    }

    @Override
    protected String failureDetail(Contact contact) {
        return "No answer on " + mask(contact.getPhone());
    }

    @Override
    protected double baseFailureRate() {
        // Calls are the most likely channel to go unanswered.
        return 0.15;
    }
}
