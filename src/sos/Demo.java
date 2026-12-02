package sos;

import sos.exception.InvalidContactException;
import sos.model.Severity;
import sos.model.SosAlert;
import sos.service.AlertService;
import sos.service.ContactService;
import sos.storage.DataStore;
import sos.ui.Renderer;
import sos.util.Style;

import java.io.IOException;

/**
 * Scripted end-to-end walkthrough. Exercises every requirement in order so the
 * project can be demonstrated without typing anything.
 */
public final class Demo {

    private Demo() {
    }

    public static void run(ContactService contacts, AlertService alerts, Renderer out, DataStore store) {
        out.header("Scripted demo - no input required");
        out.note("This runs through registration -> alert -> routing -> triage -> history.");

        out.section("Step 1: Registered emergency contacts");
        out.note("Sorted by priority then name, via Contact's Comparable implementation.");
        out.contactTable(contacts.all());

        out.section("Step 2: Raise a CRITICAL alert");
        out.note("Contacts are notified on separate threads, then joined before we read results.");
        SosAlert critical = alerts.raise(Severity.CRITICAL, "Sector 14, Gurugram - Flat 402",
                "Chest pain, breathing difficulty. Unable to speak.");
        out.alertCard(critical);

        out.section("Step 3: Raise a HIGH-severity alert");
        SosAlert high = alerts.raise(Severity.HIGH, "Office parking lot, Cyber City",
                "Twisted ankle, cannot walk. Building security informed.");
        out.alertCard(high);

        out.section("Step 4: Dispatch queue is a PriorityQueue");
        out.note("The HIGH alert was raised last but the CRITICAL one is the heap head.");
        out.alertTable(alerts.queueSnapshot());
        SosAlert head = alerts.peekNext();
        if (head != null) {
            out.note("peekNext() -> " + Style.bold(head.getId()) + " (O(1), does not remove)");
        }

        out.section("Step 5: One contact responds, the other alert is escalated");
        alerts.acknowledge(high, "Rohan Verma (Friend)");
        out.info(high.getId() + " acknowledged by a contact.");
        out.note("An acknowledged alert now ranks below one nobody has touched.");
        out.alertTable(alerts.queueSnapshot());

        if (alerts.escalate(high)) {
            out.info("Severity raised to " + high.getSeverity() + ", contacts re-notified.");
            alerts.resend(high);
        } else {
            out.warn("Already CRITICAL - nothing to escalate.");
        }
        out.note("Escalation mutates a key that is inside the heap, so the queue is rebuilt.");
        int resent = alerts.resend(critical);
        out.info("Reminder round for the critical alert: " + resent + " attempt(s).");

        out.section("Step 6: Resolve the acknowledged alert");
        alerts.resolve(high, "Friend picked up the caller, first aid applied.");
        out.info(high.getId() + " resolved.");

        out.section("Step 7: Alert history");
        out.alertTable(alerts.all());

        out.section("Step 8: O(1) lookup by id through the HashMap index");
        SosAlert found = alerts.byId(critical.getId());
        out.info("byId(" + critical.getId() + ") -> " + found.getSeverity() + " " + found.getStatus());

        out.section("Step 9: Full detail of the critical alert");
        out.alertCard(critical);

        out.section("Step 10: Dashboard with the severity x channel matrix");
        out.stats(alerts.stats(), alerts.severityBreakdown(), alerts.channelTotals(), alerts.queueSize());
        out.deliveryMatrix(alerts.deliveryMatrix());

        boolean saved = persist(alerts, store);
        out.section("Summary");
        out.note("Alerts persist between runs: " + (saved
                ? Style.green("saved to " + store.directory().toAbsolutePath())
                : Style.red("could not save - see the error above")));
        out.note("Run without --demo for the interactive menu.");
        out.note("Run with --race to see the race condition and its fix.");
    }

    private static boolean persist(AlertService alerts, DataStore store) {
        try {
            alerts.save();
            return true;
        } catch (IOException e) {
            System.out.println("  " + Style.red("Save failed: " + e.getMessage()));
            return false;
        }
    }
}
