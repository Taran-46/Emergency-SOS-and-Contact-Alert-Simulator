package sos.model;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A single SOS alert: severity, location, life cycle, notifications and a timeline.
 * Natural ordering puts the most urgent alert first (used by the dispatch queue).
 */
public class SosAlert implements Comparable<SosAlert> {

    private static final DateTimeFormatter EVENT_STAMP =
            DateTimeFormatter.ofPattern("dd MMM HH:mm", Locale.ENGLISH);

    private final String id;
    private Severity severity;
    private AlertStatus status;
    private final LocalDateTime createdAt;
    private LocalDateTime acknowledgedAt;
    private LocalDateTime resolvedAt;
    private String location;
    private String description;
    private final List<Notification> notifications = new ArrayList<>();
    private final List<String> timeline = new ArrayList<>();

    public SosAlert(String id, Severity severity, String location, String description, LocalDateTime createdAt) {
        this.id = id;
        this.severity = severity;
        this.status = AlertStatus.OPEN;
        this.location = (location == null || location.isBlank()) ? "Unknown location" : location;
        this.description = description == null ? "" : description;
        this.createdAt = createdAt == null ? LocalDateTime.now() : createdAt;
        log("Alert created with " + severity + " severity at " + this.location, this.createdAt);
    }

    /** Rebuilds an alert loaded from disk (without the synthetic creation event). */
    public static SosAlert restored(String id, Severity severity, AlertStatus status,
                                    LocalDateTime createdAt, LocalDateTime acknowledgedAt,
                                    LocalDateTime resolvedAt, String location, String description) {
        SosAlert alert = new SosAlert(id, severity, location, description, createdAt);
        alert.status = status == null ? AlertStatus.OPEN : status;
        alert.acknowledgedAt = acknowledgedAt;
        alert.resolvedAt = resolvedAt;
        alert.timeline.clear();
        return alert;
    }

    public String getId() {
        return id;
    }

    public Severity getSeverity() {
        return severity;
    }

    public AlertStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getAcknowledgedAt() {
        return acknowledgedAt;
    }

    public LocalDateTime getResolvedAt() {
        return resolvedAt;
    }

    public String getLocation() {
        return location;
    }

    public String getDescription() {
        return description;
    }

    public List<Notification> getNotifications() {
        return Collections.unmodifiableList(notifications);
    }

    public List<String> getTimeline() {
        return Collections.unmodifiableList(timeline);
    }

    public boolean isOpen() {
        return status != AlertStatus.RESOLVED;
    }

    public long getAgeMinutes() {
        return Math.max(0, Duration.between(createdAt, LocalDateTime.now()).toMinutes());
    }

    /** Open and still waiting for an acknowledgement past the severity's window. */
    public boolean isOverdue() {
        return status == AlertStatus.OPEN
                && getAgeMinutes() > severity.getResponseWindowMinutes();
    }

    /** Minutes between creation and acknowledgement, or null when never acknowledged. */
    public Long getResponseMinutes() {
        if (acknowledgedAt == null) {
            return null;
        }
        return Math.max(0, Duration.between(createdAt, acknowledgedAt).toMinutes());
    }

    public void addNotification(Notification notification) {
        notifications.add(notification);
    }

    public void addEvent(String text) {
        log(text, LocalDateTime.now());
    }

    /** Used when loading persisted timeline lines. */
    public void addTimelineEntry(String rawLine) {
        timeline.add(rawLine);
    }

    private void log(String text, LocalDateTime at) {
        timeline.add("[" + at.format(EVENT_STAMP) + "] " + text);
    }

    public void acknowledge(String who) {
        this.status = AlertStatus.ACKNOWLEDGED;
        this.acknowledgedAt = LocalDateTime.now();
        Long minutes = getResponseMinutes();
        String by = (who == null || who.isBlank()) ? "a contact" : who;
        addEvent("Acknowledged by " + by + " after " + (minutes == null ? 0 : minutes) + " min");
    }

    /** Raises severity one step and logs it. Returns false when already CRITICAL. */
    public boolean escalate() {
        Severity previous = severity;
        severity = severity.upgrade();
        if (severity == previous) {
            return false;
        }
        addEvent("Severity escalated from " + previous + " to " + severity);
        return true;
    }

    public void resolve(String note) {
        this.status = AlertStatus.RESOLVED;
        this.resolvedAt = LocalDateTime.now();
        String trimmed = note == null ? "" : note.trim();
        addEvent(trimmed.isEmpty() ? "Alert resolved" : "Alert resolved - " + trimmed);
    }

    @Override
    public int compareTo(SosAlert other) {
        int bySeverity = Integer.compare(other.severity.getLevel(), this.severity.getLevel());
        if (bySeverity != 0) {
            return bySeverity;
        }
        return this.createdAt.compareTo(other.createdAt);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SosAlert)) {
            return false;
        }
        SosAlert alert = (SosAlert) other;
        return Objects.equals(this.id, alert.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return id + " [" + severity + "] " + status;
    }
}
