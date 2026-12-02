package sos.model;

/** Life cycle of an SOS alert. */
public enum AlertStatus {
    OPEN("Open"),
    ACKNOWLEDGED("Acknowledged"),
    RESOLVED("Resolved");

    private final String label;

    AlertStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public static AlertStatus fromLabel(String text) {
        if (text != null) {
            String wanted = text.trim();
            for (AlertStatus status : values()) {
                if (status.label.equalsIgnoreCase(wanted) || status.name().equalsIgnoreCase(wanted)) {
                    return status;
                }
            }
        }
        return OPEN;
    }

    @Override
    public String toString() {
        return label;
    }
}
