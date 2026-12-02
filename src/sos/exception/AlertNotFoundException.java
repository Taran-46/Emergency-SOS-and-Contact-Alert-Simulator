package sos.exception;

/**
 * Thrown when an alert is looked up by an id that does not exist.
 *
 * Unchecked on purpose: this is a programming or state error, not something
 * the user can correct by retyping. Callers that can recover (the menu) catch
 * it and print a message; other callers are allowed to fail loudly.
 */
public class AlertNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String alertId;

    public AlertNotFoundException(String alertId) {
        super("No alert found with id " + alertId);
        this.alertId = alertId;
    }

    public String getAlertId() {
        return alertId;
    }
}
