package sos.exception;

/**
 * Thrown when a contact record cannot be created because the supplied data is
 * not usable (bad phone number, malformed email).
 *
 * Checked on purpose: a bad phone number is a recoverable condition caused by
 * user input. The caller is expected to show the message and prompt again, so
 * forcing the caller to acknowledge the failure is the right design.
 */
public class InvalidContactException extends Exception {

    private static final long serialVersionUID = 1L;

    private final String field;

    public InvalidContactException(String field, String message) {
        super(message);
        this.field = field;
    }

    /** Which input was rejected: "phone", "email" or "name". */
    public String getField() {
        return field;
    }
}
