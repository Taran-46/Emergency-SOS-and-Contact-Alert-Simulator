package sos.exception;

import java.io.IOException;

/**
 * Thrown when an alert is raised but there is nobody to send it to.
 *
 * Checked, because the alert still exists and the caller must carry on and
 * record the fact rather than treating it as a crash. The service catches this
 * and writes it into the alert timeline.
 */
public class NoActiveContactsException extends IOException {

    private static final long serialVersionUID = 1L;

    public NoActiveContactsException(String message) {
        super(message);
    }
}
