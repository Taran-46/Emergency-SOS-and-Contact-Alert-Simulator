package sos.model;

import java.time.LocalDateTime;
import java.util.Objects;

/** One simulated delivery attempt to one contact over one channel. */
public class Notification {

    public enum Status {
        DELIVERED("Delivered"),
        FAILED("Failed");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        public static Status fromLabel(String text) {
            if (text != null) {
                for (Status status : values()) {
                    if (status.label.equalsIgnoreCase(text.trim()) || status.name().equalsIgnoreCase(text.trim())) {
                        return status;
                    }
                }
            }
            return FAILED;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private final String contactId;
    private final String contactName;
    private final String channel;
    private final Status status;
    private final LocalDateTime sentAt;
    private final String detail;

    public Notification(String contactId, String contactName, String channel,
                        Status status, LocalDateTime sentAt, String detail) {
        this.contactId = contactId;
        this.contactName = contactName;
        this.channel = channel;
        this.status = status;
        this.sentAt = sentAt == null ? LocalDateTime.now() : sentAt;
        this.detail = detail == null ? "" : detail;
    }

    public String getContactId() {
        return contactId;
    }

    public String getContactName() {
        return contactName;
    }

    public String getChannel() {
        return channel;
    }

    public Status getStatus() {
        return status;
    }

    public LocalDateTime getSentAt() {
        return sentAt;
    }

    public String getDetail() {
        return detail;
    }

    public boolean isDelivered() {
        return status == Status.DELIVERED;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Notification)) {
            return false;
        }
        Notification that = (Notification) o;
        return Objects.equals(contactId, that.contactId)
                && Objects.equals(channel, that.channel)
                && status == that.status
                && Objects.equals(sentAt, that.sentAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(contactId, channel, status, sentAt);
    }

    @Override
    public String toString() {
        return channel + " -> " + contactName + ": " + status + " (" + detail + ")";
    }
}
