package sos.ui;

import sos.model.AlertStatus;
import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;
import sos.util.Style;
import sos.util.Table;
import sos.util.Text;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** All the read-only output: tables, alert cards, dashboards. */
public class Renderer {

    public static final int WIDTH = 78;

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.ENGLISH);

    public void header(String subtitle) {
        System.out.println();
        System.out.println("  " + Style.red(Text.rule('=', WIDTH)));
        System.out.println("  " + Style.bold(Style.red("EMERGENCY SOS & CONTACT ALERT SIMULATOR")));
        if (subtitle != null && !subtitle.isBlank()) {
            System.out.println("  " + Style.dim(subtitle));
        }
        System.out.println("  " + Style.red(Text.rule('=', WIDTH)));
    }

    public void section(String title) {
        System.out.println();
        System.out.println("  " + Style.bold(Style.cyan(title)));
        System.out.println("  " + Style.dim(Text.rule('-', Math.min(WIDTH, title.length() + 4))));
    }

    public void note(String text) {
        System.out.println("  " + Style.dim(text));
    }

    public void info(String text) {
        System.out.println("  " + Style.green("[ok] ") + text);
    }

    public void warn(String text) {
        System.out.println("  " + Style.yellow("[!] ") + text);
    }

    public void error(String text) {
        System.out.println("  " + Style.red("[x] ") + text);
    }

    // -------------------------------------------------------------- contacts

    public void contactTable(List<Contact> contacts) {
        if (contacts.isEmpty()) {
            note("No contacts to show.");
            return;
        }
        Table table = new Table(new String[]{"#", "ID", "Name", "Phone", "Email", "Relation", "Prio", "Status"});
        table.align(0, Table.Align.RIGHT).align(6, Table.Align.CENTER);
        int index = 1;
        for (Contact c : contacts) {
            table.row(index++, c.getId(), c.getName(),
                    c.hasPhone() ? c.getPhone() : Style.dim("-"),
                    c.hasEmail() ? Text.shorten(c.getEmail(), 24) : Style.dim("-"),
                    c.getRelationship(), c.getPriority(),
                    c.isActive() ? Style.green("active") : Style.dim("paused"));
        }
        table.print();
    }

    public void contactCard(Contact c) {
        section("Contact " + c.getId());
        System.out.println("  Name        : " + Style.bold(c.getName()));
        System.out.println("  Relationship: " + c.getRelationship());
        System.out.println("  Phone       : " + (c.hasPhone() ? c.getPhone() : Style.dim("not set")));
        System.out.println("  Email       : " + (c.hasEmail() ? c.getEmail() : Style.dim("not set")));
        System.out.println("  Priority    : " + priorityLabel(c.getPriority()));
        System.out.println("  Status      : " + (c.isActive() ? Style.green("active") : Style.dim("paused")));
    }

    public static String priorityLabel(int priority) {
        String tag = switch (priority) {
            case 1 -> Style.red("P1 immediate family");
            case 2 -> Style.yellow("P2 close circle");
            case 3 -> "P3 trusted";
            case 4 -> Style.dim("P4 backup");
            default -> Style.dim("P5 low");
        };
        return priority + " (" + tag + ")";
    }

    // ---------------------------------------------------------------- alerts

    public void alertTable(List<SosAlert> alerts) {
        if (alerts.isEmpty()) {
            note("No alerts to show.");
            return;
        }
        Table table = new Table(new String[]{"#", "ID", "Severity", "Status", "Location", "Age", "Notif"});
        table.align(0, Table.Align.RIGHT).align(5, Table.Align.RIGHT).align(6, Table.Align.RIGHT);
        int index = 1;
        for (SosAlert a : alerts) {
            table.row(index++, a.getId(), severityTag(a.getSeverity()), statusTag(a),
                    Text.shorten(a.getLocation(), 22),
                    a.isOverdue() ? Style.red(a.getAgeMinutes() + "m") : a.getAgeMinutes() + "m",
                    a.getNotifications().size());
        }
        table.print();
    }

    public void alertCard(SosAlert a) {
        String bar = a.getSeverity().isCritical() ? Style.red(Text.rule('=', WIDTH))
                : Style.dim(Text.rule('-', WIDTH));
        System.out.println();
        System.out.println("  " + bar);
        System.out.println("  " + Style.bold(a.getId()) + "   " + severityTag(a.getSeverity())
                + "   " + statusTag(a));
        System.out.println("  " + Style.dim(Text.rule('-', WIDTH)));
        System.out.println("  Location    : " + a.getLocation());
        System.out.println("  Description : " + (a.getDescription().isBlank() ? Style.dim("none") : a.getDescription()));
        System.out.println("  Raised      : " + a.getCreatedAt().format(STAMP)
                + Style.dim("  (response window " + a.getSeverity().getResponseWindowMinutes() + " min)"));
        System.out.println("  Age         : " + a.getAgeMinutes() + " min"
                + (a.isOverdue() ? "  " + Style.red("OVERDUE - nobody has acknowledged") : ""));
        if (a.getAcknowledgedAt() != null) {
            System.out.println("  Acknowledged: " + a.getAcknowledgedAt().format(STAMP)
                    + Style.dim("  (" + a.getResponseMinutes() + " min)"));
        }
        if (a.getResolvedAt() != null) {
            System.out.println("  Resolved    : " + a.getResolvedAt().format(STAMP));
        }
        System.out.println("  " + Style.dim(Text.rule('-', WIDTH)));

        List<Notification> notifications = a.getNotifications();
        if (notifications.isEmpty()) {
            note("No notifications were sent for this alert.");
        } else {
            Table table = new Table(new String[]{"Channel", "Contact", "Result", "Detail"});
            for (Notification n : notifications) {
                table.row(channelTag(n.getChannel()), Text.shorten(n.getContactName(), 18),
                        n.isDelivered() ? Style.green("delivered") : Style.red("failed"),
                        Style.dim(Text.shorten(n.getDetail(), 36)));
            }
            table.print();
        }

        List<String> timeline = a.getTimeline();
        if (!timeline.isEmpty()) {
            section("Timeline");
            timeline.forEach(line -> System.out.println("  " + Style.dim(">") + " " + line));
        }
    }

    public static String severityTag(Severity severity) {
        return switch (severity) {
            case CRITICAL -> Style.red(Style.bold("CRITICAL"));
            case HIGH -> Style.magenta("HIGH");
            case MEDIUM -> Style.yellow("MEDIUM");
            default -> Style.cyan("LOW");
        };
    }

    public static String statusTag(SosAlert alert) {
        if (alert.getStatus() == AlertStatus.RESOLVED) {
            return Style.dim("Resolved");
        }
        if (alert.isOverdue()) {
            return Style.red("Overdue");
        }
        return switch (alert.getStatus()) {
            case ACKNOWLEDGED -> Style.green("Acknowledged");
            default -> Style.yellow("Open");
        };
    }

    public static String channelTag(String channel) {
        return switch (channel) {
            case "CALL" -> Style.magenta("CALL ");
            case "SMS" -> Style.cyan("SMS  ");
            default -> Style.blue("EMAIL");
        };
    }

    // ------------------------------------------------------------ dashboards

    public void stats(sos.service.AlertService.Stats s, Map<Severity, Integer> bySeverity,
                      Map<String, Long> byChannel, int queueSize) {
        section("Overview");
        Table summary = new Table(new String[]{"Metric", "Value"});
        summary.align(1, Table.Align.RIGHT);
        summary.row("Alerts raised", s.total());
        summary.row("Currently open", s.open());
        summary.row("Acknowledged", s.acknowledged());
        summary.row("Resolved", s.resolved());
        summary.row("Critical & open", s.criticalOpen() == 0 ? "0" : Style.red(String.valueOf(s.criticalOpen())));
        summary.row("Overdue", s.overdue() == 0 ? "0" : Style.red(String.valueOf(s.overdue())));
        summary.row("Notification delivery", String.format(Locale.ENGLISH, "%.1f%%", s.deliveryRate()));
        summary.row("Avg acknowledgement", String.format(Locale.ENGLISH, "%.1f min", s.avgResponseMinutes()));
        summary.row("In dispatch queue", queueSize);
        summary.print();

        section("Alerts by severity");
        Table severity = new Table(new String[]{"Severity", "Count", "Breakdown"});
        severity.align(1, Table.Align.RIGHT);
        int max = 0;
        for (Integer count : bySeverity.values()) {
            if (count.intValue() > max) {
                max = count.intValue();
            }
        }
        if (max == 0) {
            max = 1;
        }
        for (Map.Entry<Severity, Integer> entry : bySeverity.entrySet()) {
            if (entry.getValue().intValue() == 0) {
                continue;
            }
            severity.row(severityTag(entry.getKey()), entry.getValue(), bar(entry.getValue(), max));
        }
        if (severity.isEmpty()) {
            note("No alerts recorded yet.");
        } else {
            severity.print();
        }

        if (!byChannel.isEmpty()) {
            section("Notifications by channel");
            Table channels = new Table(new String[]{"Channel", "Sent"});
            channels.align(1, Table.Align.RIGHT);
            for (Map.Entry<String, Long> entry : byChannel.entrySet()) {
                channels.row(channelTag(entry.getKey()), entry.getValue());
            }
            channels.print();
        }
    }

    /**
     * Prints the severity-by-channel delivery grid straight out of the
     * two-dimensional int array, with row and column totals.
     */
    public void deliveryMatrix(sos.notify.DeliveryMatrix matrix) {
        if (matrix.grandTotal() == 0) {
            return;
        }
        section("Delivery matrix (severity x channel)");
        note("Each cell shows delivered/attempted, with a percentage when non-zero.");

        Table table = new Table(new String[]{"Severity", "CALL", "SMS", "EMAIL", "Row total"});
        table.align(1, Table.Align.RIGHT);
        table.align(2, Table.Align.RIGHT);
        table.align(3, Table.Align.RIGHT);
        table.align(4, Table.Align.RIGHT);

        for (int row = 0; row < matrix.rowCount(); row++) {
            if (matrix.rowTotal(row) == 0) {
                continue;
            }
            table.row(
                    severityTag(matrix.severityAt(row)),
                    cellText(matrix, row, 0),
                    cellText(matrix, row, 1),
                    cellText(matrix, row, 2),
                    matrix.rowTotal(row));
        }

        table.row(Style.bold("Column total"),
                matrix.columnTotal(0),
                matrix.columnTotal(1),
                matrix.columnTotal(2),
                Style.bold(String.valueOf(matrix.grandTotal())));
        table.print();
    }

    private static String cellText(sos.notify.DeliveryMatrix matrix, int row, int col) {
        int attempts = matrix.attemptCount(row, col);
        if (attempts == 0) {
            return Style.dim("-");
        }
        return matrix.deliveredCount(row, col) + "/" + attempts;
    }

    private static String bar(int value, int max) {
        int width = 30;
        int filled = max == 0 ? 0 : Math.max(1, Math.round((float) value / max * width));
        return Style.red("-".repeat(filled)) + Style.dim("-".repeat(Math.max(0, width - filled)));
    }

    public void statsOnly(sos.service.AlertService.Stats s) {
        System.out.println("  " + Style.dim(String.format(Locale.ENGLISH,
                "alerts %d | open %d | critical %d | overdue %d | delivery %.0f%%",
                s.total(), s.open(), s.criticalOpen(), s.overdue(), s.deliveryRate())));
    }
}
