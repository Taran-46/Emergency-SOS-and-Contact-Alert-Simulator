package sos.ui;

import sos.model.AlertStatus;
import sos.model.Contact;
import sos.model.Severity;
import sos.model.SosAlert;
import sos.service.AlertService;
import sos.service.ContactService;
import sos.util.Console;
import sos.util.Style;
import sos.util.Text;

import java.io.IOException;
import java.util.List;

/** The menu-driven shell. Every sub-menu returns to the main menu on 0. */
public class Menu {

    private final Console in;
    private final Renderer out;
    private final ContactService contacts;
    private final AlertService alerts;
    private final Runnable saveHook;

    public Menu(Console in, Renderer out, ContactService contacts, AlertService alerts, Runnable saveHook) {
        this.in = in;
        this.out = out;
        this.contacts = contacts;
        this.alerts = alerts;
        this.saveHook = saveHook;
    }

    public void run() {
        boolean running = true;
        while (running && !in.isEof()) {
            out.header("Console simulator | " + contacts.all().size() + " contacts | "
                    + alerts.queueSize() + " in queue");
            System.out.println();
            System.out.println("  " + Style.bold(" 1") + "  Raise an SOS alert");
            System.out.println("  " + Style.bold(" 2") + "  Dispatch queue (prioritised)");
            System.out.println("  " + Style.bold(" 3") + "  Alert history");
            System.out.println("  " + Style.bold(" 4") + "  Manage emergency contacts");
            System.out.println("  " + Style.bold(" 5") + "  Dashboard & statistics");
            System.out.println("  " + Style.bold(" 6") + "  Response playbook");
            System.out.println("  " + Style.bold(" 0") + "  Exit");
            System.out.println();
            out.statsOnly(alerts.stats());

            int choice = in.readOptionalInt("\n  Choose an option: ", 0, 6);
            if (in.isEof()) {
                break;
            }
            switch (choice) {
                case 1 -> raiseAlert();
                case 2 -> queueMenu();
                case 3 -> historyMenu();
                case 4 -> contactsMenu();
                case 5 -> dashboardMenu();
                case 6 -> playbookMenu();
                case 0, -1 -> running = false;
                default -> {
                    // unreachable; readOptionalInt validates the range
                }
            }
        }
        System.out.println("\n  " + Style.dim("Stay safe. Simulator closed."));
    }

    // ---------------------------------------------------------- raise alert

    private void raiseAlert() {
        out.section("Raise an SOS alert");
        out.note("Press 0 at any prompt to cancel.");

        Severity severity = chooseSeverity("  Severity (1 Low, 2 Medium, 3 High, 4 Critical): ");
        if (severity == null) {
            out.warn("Alert cancelled.");
            return;
        }

        String location = in.readText("  Location (blank = Unknown): ");
        if (location.equals("0")) {
            out.warn("Alert cancelled.");
            return;
        }
        String description = in.readText("  What happened? (blank = none): ");

        out.section("Confirm");
        System.out.println("  Severity : " + Renderer.severityTag(severity));
        System.out.println("  Location : " + (location.isBlank() ? "Unknown location" : location));
        System.out.println("  Details  : " + (description.isBlank() ? "none" : description));
        System.out.println("  Contacts : " + contacts.countActive() + " active will be notified");
        out.note("Channels for " + severity + ": " + channelPlan(severity));

        if (!in.confirm("\n  Send this alert?")) {
            out.warn("Alert cancelled.");
            return;
        }

        System.out.println();
        out.note("Simulating notification round...");
        SosAlert alert = alerts.raise(severity, location, description);
        persist();

        out.info("Alert " + alert.getId() + " created.");
        out.alertCard(alert);
        out.note("\n  Acknowledge it from the dispatch queue (option 2) to close the loop.");
        in.pause();
    }

    private Severity chooseSeverity(String prompt) {
        int choice = in.readOptionalInt(prompt, 0, 4);
        return switch (choice) {
            case 1 -> Severity.LOW;
            case 2 -> Severity.MEDIUM;
            case 3 -> Severity.HIGH;
            case 4 -> Severity.CRITICAL;
            default -> null;
        };
    }

    private String channelPlan(Severity severity) {
        return switch (severity) {
            case CRITICAL -> "CALL + SMS + EMAIL";
            case HIGH -> "CALL + SMS";
            case MEDIUM -> "SMS + EMAIL";
            default -> "SMS";
        };
    }

    // -------------------------------------------------------- dispatch queue

    private void queueMenu() {
        boolean back = false;
        while (!back) {
            out.section("Dispatch queue - most urgent first");
            List<SosAlert> queue = alerts.queueSnapshot();
            if (queue.isEmpty()) {
                out.info("Queue is empty. Every alert has been resolved.");
                in.pause();
                return;
            }
            out.alertTable(queue);
            SosAlert next = alerts.peekNext();
            if (next == null) {
                out.info("Queue is empty. Every alert has been resolved.");
                in.pause();
                return;
            }
            System.out.println();
            out.note("Next up (PriorityQueue head): " + Style.bold(next.getId()) + " "
                    + Renderer.severityTag(next.getSeverity()) + " at " + next.getLocation());

            System.out.println();
            System.out.println("  " + Style.bold("1") + "  View next alert in detail");
            System.out.println("  " + Style.bold("2") + "  Acknowledge next alert");
            System.out.println("  " + Style.bold("3") + "  Escalate next alert");
            System.out.println("  " + Style.bold("4") + "  Resend notifications for next alert");
            System.out.println("  " + Style.bold("5") + "  Resolve next alert");
            System.out.println("  " + Style.bold("6") + "  Open a specific alert by ID");
            System.out.println("  " + Style.bold("0") + "  Back");

            int choice = in.readOptionalInt("\n  Choose: ", 0, 6);
            switch (choice) {
                case 1 -> { out.alertCard(next); in.pause(); }
                case 2 -> {
                    String who = in.readOptional("  Acknowledged by (name)", "dispatch operator");
                    alerts.acknowledge(next, who);
                    persist();
                    out.info(next.getId() + " acknowledged. Response time logged.");
                    in.pause();
                }
                case 3 -> {
                    if (next.getSeverity().isCritical()) {
                        out.warn("Already CRITICAL - cannot escalate further.");
                    } else if (in.confirm("  Escalate " + next.getId() + " to a higher severity and re-notify?")) {
                        alerts.escalate(next);
                        alerts.refreshQueue();
                        int sent = alerts.resend(next);
                        persist();
                        out.info("Escalated to " + next.getSeverity() + ", " + sent + " notification(s) re-sent.");
                    }
                    in.pause();
                }
                case 4 -> {
                    int sent = alerts.resend(next);
                    persist();
                    out.info(sent + " notification(s) re-sent for " + next.getId() + ".");
                    in.pause();
                }
                case 5 -> {
                    String note = in.readOptional("  Resolution note", "handled");
                    alerts.resolve(next, note);
                    persist();
                    out.info(next.getId() + " resolved and removed from the queue.");
                    in.pause();
                }
                case 6 -> { openAlertById(); }
                case 0, -1 -> back = true;
                default -> { }
            }
        }
    }

    // -------------------------------------------------------------- history

    private void historyMenu() {
        boolean back = false;
        while (!back) {
            out.section("Alert history");
            List<SosAlert> all = alerts.all();
            out.alertTable(all);

            System.out.println();
            System.out.println("  " + Style.bold("1") + "  Only open alerts");
            System.out.println("  " + Style.bold("2") + "  Only resolved alerts");
            System.out.println("  " + Style.bold("3") + "  Filter by severity");
            System.out.println("  " + Style.bold("4") + "  Open an alert by ID");
            System.out.println("  " + Style.bold("5") + "  Show overdue alerts");
            System.out.println("  " + Style.bold("0") + "  Back");

            int choice = in.readOptionalInt("\n  Choose: ", 0, 5);
            switch (choice) {
                case 1 -> { out.alertTable(alerts.open()); in.pause(); }
                case 2 -> { out.alertTable(alerts.filterByStatus(AlertStatus.RESOLVED)); in.pause(); }
                case 3 -> {
                    Severity severity = chooseSeverity("  Severity (1 Low, 2 Medium, 3 High, 4 Critical): ");
                    if (severity == null) {
                        continue;
                    }
                    out.alertTable(alerts.filterBySeverity(severity));
                    in.pause();
                }
                case 4 -> openAlertById();
                case 5 -> {
                    List<SosAlert> overdue = alerts.overdue();
                    if (overdue.isEmpty()) {
                        out.info("Nothing overdue right now.");
                    } else {
                        out.alertTable(overdue);
                    }
                    in.pause();
                }
                case 0, -1 -> back = true;
                default -> { }
            }
        }
    }

    private void openAlertById() {
        String id = in.readText("  Alert ID (example SOS-20261123-001): ");
        if (id.equals("0")) {
            return;
        }
        SosAlert alert;
        try {
            alert = alerts.byId(id);
        } catch (sos.exception.AlertNotFoundException e) {
            // Unchecked exception, caught here because this is the one place
            // where a missing id is a normal user mistake worth recovering from.
            out.error(e.getMessage());
            in.pause();
            return;
        }
        out.alertCard(alert);
        if (alert.isOpen()) {
            System.out.println();
            System.out.println("  " + Style.bold("1") + "  Acknowledge    "
                    + Style.bold("2") + "  Escalate    "
                    + Style.bold("3") + "  Resend    "
                    + Style.bold("4") + "  Resolve    " + Style.bold("0") + "  Close");
            int choice = in.readOptionalInt("  Choose: ", 0, 4);
            switch (choice) {
                case 1 -> {
                    String who = in.readOptional("  Acknowledged by", "dispatch operator");
                    alerts.acknowledge(alert, who);
                    persist();
                    out.info("Acknowledged.");
                }
                case 2 -> {
                    alerts.escalate(alert);
                    alerts.resend(alert);
                    persist();
                    out.info("Escalated to " + alert.getSeverity() + " and re-notified.");
                }
                case 3 -> {
                    alerts.resend(alert);
                    persist();
                    out.info("Notifications re-sent.");
                }
                case 4 -> {
                    String note = in.readOptional("  Resolution note", "handled");
                    alerts.resolve(alert, note);
                    persist();
                    out.info("Resolved.");
                }
                default -> { }
            }
        }
        in.pause();
    }

    // ------------------------------------------------------------- contacts

    private void contactsMenu() {
        boolean back = false;
        while (!back) {
            out.section("Emergency contacts");
            out.contactTable(contacts.all());

            System.out.println();
            System.out.println("  " + Style.bold("1") + "  Register new contact");
            System.out.println("  " + Style.bold("2") + "  Edit contact");
            System.out.println("  " + Style.bold("3") + "  Remove contact");
            System.out.println("  " + Style.bold("4") + "  Pause / resume contact");
            System.out.println("  " + Style.bold("5") + "  Search contacts");
            System.out.println("  " + Style.bold("0") + "  Back");

            int choice = in.readOptionalInt("\n  Choose: ", 0, 5);
            switch (choice) {
                case 1 -> addContact();
                case 2 -> editContact();
                case 3 -> removeContact();
                case 4 -> toggleContact();
                case 5 -> searchContacts();
                case 0, -1 -> back = true;
                default -> { }
            }
        }
    }

    private void addContact() {
        out.section("Register new contact");
        out.note("Press 0 at any prompt to cancel.");

        String name = in.readValidated("  Full name: ", "Name cannot be empty.",
                v -> !v.equals("0") && v.length() >= 2);
        if (name.equals("0")) {
            return;
        }
        String phone = in.readValidated("  Phone (+country code ok, 3-15 digits): ",
                "Enter a phone number with 3 to 15 digits, or 0 to cancel.",
                v -> v.equals("0") || Text.isValidPhone(v));
        if (phone.equals("0")) {
            out.warn("Cancelled.");
            return;
        }
        if (contacts.hasDuplicatePhone(phone)) {
            out.warn("That phone number is already registered.");
            if (!in.confirm("  Add anyway?")) {
                return;
            }
        }
        String email = in.readValidatedAllowBlank("  Email (blank to skip): ",
                "Enter a valid email, blank to skip, or 0 to cancel.",
                v -> v.equals("0") || Text.isValidEmail(v));
        if (email.equals("0")) {
            out.warn("Cancelled.");
            return;
        }
        String relation = in.readOptional("  Relationship (e.g. Mother, Friend, Doctor)", "Contact");
        int priority = in.readOptionalInt("  Priority 1 (highest) to 5 (lowest) [default 3]: ", 1, 5);
        if (priority == -1) {
            priority = 3;
        }

        try {
            Contact contact = contacts.add(name, phone, email,
                    relation == null ? "Contact" : relation, priority);
            persistQuietly();
            out.info("Registered " + contact.getName() + " as " + contact.getId() + ".");
        } catch (sos.exception.InvalidContactException e) {
            // Checked exception: the service refused the record, so report the
            // field and let the operator try again from the menu.
            out.error("Could not register contact: " + e.getMessage());
            out.note("Rejected field: " + e.getField());
        }
        in.pause();
    }

    private void editContact() {
        Contact contact = pickContact("  Contact number to edit (0 to cancel): ");
        if (contact == null) {
            return;
        }
        out.contactCard(contact);
        out.note("Press Enter to keep the current value.");

        contact.setName(in.readOptional("  Name", contact.getName()));
        String phone = in.readOptional("  Phone", contact.getPhone());
        if (Text.isValidPhone(phone)) {
            contact.setPhone(phone);
        } else if (!phone.equals(contact.getPhone())) {
            out.warn("Invalid phone - keeping the previous value.");
        }
        String email = in.readOptional("  Email", contact.getEmail());
        if (email.toLowerCase().contains("@") && Text.isValidEmail(email)) {
            contact.setEmail(email);
        }
        contact.setRelationship(in.readOptional("  Relationship", contact.getRelationship()));
        int priority = in.readOptionalInt("  Priority 1-5 [" + contact.getPriority() + "]: ", 1, 5);
        if (priority != -1) {
            contact.setPriority(priority);
        }
        // the phone may have changed, so the O(1) duplicate index must be rebuilt
        contacts.rebuildPhoneIndex();
        persistQuietly();
        out.info("Contact updated.");
        in.pause();
    }

    private void removeContact() {
        Contact contact = pickContact("  Contact number to remove (0 to cancel): ");
        if (contact == null) {
            return;
        }
        if (!in.confirm("  Remove " + contact.getName() + " permanently?")) {
            return;
        }
        contacts.remove(contact.getId());
        persistQuietly();
        out.info("Contact removed.");
        in.pause();
    }

    private void toggleContact() {
        Contact contact = pickContact("  Contact number to pause/resume (0 to cancel): ");
        if (contact == null) {
            return;
        }
        contact.setActive(!contact.isActive());
        persistQuietly();
        out.info(contact.getName() + " is now " + (contact.isActive() ? "active" : "paused") + ".");
        in.pause();
    }

    private void searchContacts() {
        String keyword = in.readText("  Search name, phone or relationship: ");
        if (keyword.equals("0")) {
            return;
        }
        List<Contact> results = contacts.search(keyword);
        if (results.isEmpty()) {
            out.warn("No contacts matched \"" + keyword + "\".");
        } else {
            out.contactTable(results);
        }
        in.pause();
    }

    private Contact pickContact(String prompt) {
        List<Contact> list = contacts.all();
        if (list.isEmpty()) {
            out.warn("No contacts registered yet.");
            in.pause();
            return null;
        }
        int index = in.readOptionalInt(prompt, 1, list.size());
        if (index == -1) {
            return null;
        }
        return list.get(index - 1);
    }

    // ------------------------------------------------------------ dashboard

    private void dashboardMenu() {
        out.section("Dashboard");
        out.stats(alerts.stats(), alerts.severityBreakdown(), alerts.channelTotals(), alerts.queueSize());
        out.deliveryMatrix(alerts.deliveryMatrix());

        List<SosAlert> critical = alerts.critical();
        if (!critical.isEmpty()) {
            out.section("Critical alerts needing attention");
            out.alertTable(critical);
        }
        List<SosAlert> overdue = alerts.overdue();
        if (!overdue.isEmpty()) {
            out.section("Overdue alerts");
            out.alertTable(overdue);
        }
        in.pause();
    }

    private void playbookMenu() {
        boolean back = false;
        while (!back) {
            out.section("Response playbook");
            out.note("How the simulator triages and routes each severity.");
            System.out.println();
            System.out.println("  " + Renderer.severityTag(Severity.CRITICAL)
                    + "  CALL + SMS + EMAIL, 5 min response window.");
            out.note("     Life-threatening: notify everyone at once, escalate on silence.");
            System.out.println("  " + Renderer.severityTag(Severity.HIGH)
                    + "      CALL + SMS, 15 min window.");
            out.note("     Serious but stable: call the priority contacts first.");
            System.out.println("  " + Renderer.severityTag(Severity.MEDIUM)
                    + "    SMS + EMAIL, 60 min window.");
            out.note("     Needs help soon: written alerts are enough.");
            System.out.println("  " + Renderer.severityTag(Severity.LOW)
                    + "       SMS, 240 min window.");
            out.note("     Informational: a single text message.");

            out.section("How the queue is ordered");
            out.note("1. Alerts nobody has acknowledged come before acknowledged ones.");
            out.note("2. Within that, the highest severity wins.");
            out.note("3. Within the same severity, the oldest alert goes first.");
            out.note("The queue is a PriorityQueue (binary heap), so the head is always the");
            out.note("next alert to handle. Below the head, order is not sorted.");

            out.section("How notifications are delivered");
            out.note("One worker thread per contact, so a slow channel for one person does");
            out.note("not delay everybody else. The dispatch call joins every worker before");
            out.note("reading results. Each channel is a Notifier implementation, chosen");
            out.note("polymorphically, so adding a channel needs no engine change.");

            out.section("Try this demo flow");
            out.note("Raise a CRITICAL alert -> open the dispatch queue -> acknowledge it");
            out.note("-> escalate the other one -> check the dashboard matrix -> restart.");
            out.note(Style.dim("Outside the menu: --demo for a full scripted run,"));
            out.note(Style.dim("--race to show a race condition and its synchronized fix."));

            System.out.println();
            System.out.println("  " + Style.bold("0") + "  Back");
            int choice = in.readOptionalInt("  Choose: ", 0, 0);
            if (choice == 0 || choice == -1) {
                back = true;
            }
        }
    }

    // ---------------------------------------------------------------- saving

    private void persist() {
        try {
            saveHook.run();
        } catch (RuntimeException e) {
            out.error("Could not save data: " + e.getMessage());
        }
    }

    private void persistQuietly() {
        try {
            contacts.save();
        } catch (IOException e) {
            out.error("Could not save contacts: " + e.getMessage());
        }
    }
}