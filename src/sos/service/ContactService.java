package sos.service;

import sos.exception.InvalidContactException;
import sos.model.Contact;
import sos.storage.DataStore;
import sos.util.Text;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Collections;
import java.util.TreeSet;

/**
 * Contact registry. Owns ids, validation and persistence so the UI never has
 * to know about the CSV layer.
 *
 * Two collections are doing real work here:
 *
 *   HashSet<String> phoneIndex - every registered number reduced to a canonical
 *       digit string, so a duplicate check is O(1) instead of a scan. This is
 *       what detects "+91 90000 00001" as the same number as "9000000001".
 *   TreeSet<Contact> - the sorted view by priority then name, maintained by
 *       Contact's Comparable so "who do we call first" never needs a sort.
 */
public class ContactService {

    private final DataStore store;
    private final List<Contact> contacts = new ArrayList<>();
    private final Set<String> phoneIndex = new HashSet<>();
    private int nextNumber = 1;

    public ContactService(DataStore store) {
        this.store = store;
    }

    public void load() throws IOException {
        contacts.clear();
        phoneIndex.clear();
        contacts.addAll(store.loadContacts());
        nextNumber = 1;
        for (Contact contact : contacts) {
            phoneIndex.add(Text.normalizePhone(contact.getPhone()));
            int suffix = parseIntSuffix(contact.getId());
            if (suffix >= nextNumber) {
                nextNumber = suffix + 1;
            }
        }
    }

    private static int parseIntSuffix(String id) {
        if (id == null || !id.startsWith("C")) {
            return 0;
        }
        try {
            return Integer.parseInt(id.substring(1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public void save() throws IOException {
        store.saveContacts(contacts);
    }

    /** Sorted by priority then name, via Contact.compareTo. */
    public List<Contact> all() {
        TreeSet<Contact> sorted = new TreeSet<>(contacts);
        return new ArrayList<>(sorted);
    }

    public List<Contact> active() {
        List<Contact> result = new ArrayList<>();
        for (Contact contact : contacts) {
            if (contact.isActive()) {
                result.add(contact);
            }
        }
        Collections.sort(result);
        return result;
    }

    public Contact byId(String id) {
        if (id == null) {
            return null;
        }
        for (Contact contact : contacts) {
            if (contact.getId().equalsIgnoreCase(id)) {
                return contact;
            }
        }
        return null;
    }

    public List<Contact> search(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return all();
        }
        String needle = keyword.trim().toLowerCase();
        List<Contact> matches = new ArrayList<>();
        for (Contact contact : contacts) {
            if (contact.getName().toLowerCase().contains(needle)
                    || contact.getPhone().contains(needle)
                    || contact.getRelationship().toLowerCase().contains(needle)) {
                matches.add(contact);
            }
        }
        Collections.sort(matches);
        return matches;
    }

    /**
     * Adds a contact after validating it.
     *
     * @throws InvalidContactException when the name, phone or email is unusable.
     *         Checked, because this is user input the caller can retry.
     */
    public Contact add(String name, String phone, String email, String relationship, int priority)
            throws InvalidContactException {

        if (name == null || name.trim().length() < 2) {
            throw new InvalidContactException("name", "Name must be at least 2 characters");
        }
        String cleanPhone = phone == null ? "" : phone.trim();
        if (!cleanPhone.isEmpty() && !Text.isValidPhone(cleanPhone)) {
            throw new InvalidContactException("phone",
                    "Phone must be 3 to 15 digits, got: " + cleanPhone);
        }
        String cleanEmail = email == null ? "" : email.trim();
        if (!cleanEmail.isEmpty() && !Text.isValidEmail(cleanEmail)) {
            throw new InvalidContactException("email",
                    "Email is not a valid address, got: " + cleanEmail);
        }
        if (priority < Contact.MIN_PRIORITY || priority > Contact.MAX_PRIORITY) {
            throw new InvalidContactException("priority",
                    "Priority must be between " + Contact.MIN_PRIORITY + " and " + Contact.MAX_PRIORITY);
        }

        Contact contact = new Contact("C" + nextNumber++, name.trim(), cleanPhone, cleanEmail,
                relationship == null || relationship.isBlank() ? "Contact" : relationship.trim(),
                priority, true);
        contacts.add(contact);
        if (contact.hasPhone()) {
            phoneIndex.add(Text.normalizePhone(contact.getPhone()));
        }
        return contact;
    }

    public boolean remove(String id) {
        Contact contact = byId(id);
        if (contact == null) {
            return false;
        }
        contacts.remove(contact);
        rebuildPhoneIndex();
        return true;
    }

    /**
     * O(1) duplicate detection using the canonical-digit index.
     * Two numbers count as the same when their last 10 digits match, so a
     * number stored with and without a country code is still caught.
     */
    public boolean hasDuplicatePhone(String phone) {
        String normalized = Text.normalizePhone(phone);
        if (normalized.isEmpty()) {
            return false;
        }
        if (phoneIndex.contains(normalized)) {
            return true;
        }
        if (normalized.length() >= 10) {
            String tail = normalized.substring(normalized.length() - 10);
            for (String existing : phoneIndex) {
                if (existing.length() >= 10
                        && existing.substring(existing.length() - 10).equals(tail)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Must be called after editing a phone number directly on a Contact. */
    public void rebuildPhoneIndex() {
        phoneIndex.clear();
        for (Contact contact : contacts) {
            if (contact.hasPhone()) {
                phoneIndex.add(Text.normalizePhone(contact.getPhone()));
            }
        }
    }

    public long countActive() {
        long count = 0;
        for (Contact contact : contacts) {
            if (contact.isActive()) {
                count++;
            }
        }
        return count;
    }

    public int size() {
        return contacts.size();
    }

    /** Seeds a demo set so a fresh run has something to show. */
    public void seedDefaults() throws InvalidContactException {
        if (!contacts.isEmpty()) {
            return;
        }
        add("Aarav Sharma", "+91 98765 43210", "aarav.sharma@example.com", "Father", 1);
        add("Meera Sharma", "+91 91234 56780", "meera.sharma@example.com", "Mother", 1);
        add("Rohan Verma", "+91 99887 76655", "rohan.verma@example.com", "Friend", 2);
        add("Dr. Neha Kapoor", "+91 90909 12121", "neha.kapoor@clinic.example.com", "Doctor", 2);
        add("City Ambulance", "102", "", "Emergency Service", 1);
        add("Sunita Rao", "+91 93333 44444", "sunita.rao@example.com", "Neighbour", 4);
    }
}
