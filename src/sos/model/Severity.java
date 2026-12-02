package sos.model;

/**
 * Severity of an SOS alert.
 * Higher level = more urgent, shorter response window, more channels used.
 */
public enum Severity {
    LOW("Low", 1, 240),
    MEDIUM("Medium", 2, 60),
    HIGH("High", 3, 15),
    CRITICAL("Critical", 4, 5);

    private final String label;
    private final int level;
    private final int responseWindowMinutes;

    Severity(String label, int level, int responseWindowMinutes) {
        this.label = label;
        this.level = level;
        this.responseWindowMinutes = responseWindowMinutes;
    }

    public String getLabel() {
        return label;
    }

    public int getLevel() {
        return level;
    }

    /** How long the contacts have to react before the alert counts as overdue. */
    public int getResponseWindowMinutes() {
        return responseWindowMinutes;
    }

    public boolean isCritical() {
        return this == CRITICAL;
    }

    public boolean isAtLeast(Severity other) {
        return this.level >= other.level;
    }

    /** One step more urgent (CRITICAL stays CRITICAL). */
    public Severity upgrade() {
        if (this == LOW) {
            return MEDIUM;
        }
        if (this == MEDIUM) {
            return HIGH;
        }
        return CRITICAL;
    }

    public static Severity fromLabel(String text) {
        if (text != null) {
            String wanted = text.trim();
            for (Severity severity : values()) {
                if (severity.label.equalsIgnoreCase(wanted) || severity.name().equalsIgnoreCase(wanted)) {
                    return severity;
                }
            }
        }
        throw new IllegalArgumentException("Unknown severity: " + text);
    }

    @Override
    public String toString() {
        return label;
    }
}
