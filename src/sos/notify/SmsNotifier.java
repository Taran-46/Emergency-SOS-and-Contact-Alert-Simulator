package sos.notify;

import sos.model.Contact;

import java.util.Random;

/** Simulated text message through an SMS gateway. */
public class SmsNotifier extends AbstractNotifier {

    public SmsNotifier(Random random) {
        super(random);
    }

    @Override
    public String channel() {
        return Channels.SMS;
    }

    @Override
    protected String successDetail(Contact contact) {
        return "Text delivered to " + mask(contact.getPhone());
    }

    @Override
    protected String failureDetail(Contact contact) {
        return "Gateway timeout for " + mask(contact.getPhone());
    }

    @Override
    protected double baseFailureRate() {
        return 0.08;
    }
}
