package sos.notify;

import java.util.List;

/** Fixed set of delivery channels and their column order. */
public final class Channels {

    public static final String CALL = "CALL";
    public static final String SMS = "SMS";
    public static final String EMAIL = "EMAIL";

    /** Column order used by the delivery matrix and the channel tables. */
    public static final List<String> ALL = List.of(CALL, SMS, EMAIL);

    private Channels() {
    }

    public static int indexOf(String channel) {
        return ALL.indexOf(channel);
    }
}
