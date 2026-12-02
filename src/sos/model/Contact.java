package sos.model;

import java.util.Objects;

/**
 * A person who should be notified when an SOS alert is raised.
 * Natural ordering: priority first (1 = most important), then name.
 */
public class Contact implements Comparable<Contact> {

    public static final int MIN_PRIORITY = 1;
    public static final int MAX_PRIORITY = 5;

    private final String id;
    private String name;
    private String phone;
    private String email;
    private String relationship;
    private int priority;
    private boolean active;

    public Contact(String id, String name, String phone, String email,
                   String relationship, int priority, boolean active) {
        this.id = id;
        this.name = name;
        this.phone = phone == null ? "" : phone;
        this.email = email == null ? "" : email;
        this.relationship = relationship == null ? "Contact" : relationship;
        this.priority = priority;
        this.active = active;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone == null ? "" : phone;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email == null ? "" : email;
    }

    public String getRelationship() {
        return relationship;
    }

    public void setRelationship(String relationship) {
        this.relationship = relationship;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean hasPhone() {
        return phone != null && !phone.isBlank();
    }

    public boolean hasEmail() {
        return email != null && !email.isBlank();
    }

    @Override
    public int compareTo(Contact other) {
        int byPriority = Integer.compare(this.priority, other.priority);
        if (byPriority != 0) {
            return byPriority;
        }
        return this.name.compareToIgnoreCase(other.name);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Contact)) {
            return false;
        }
        return id.equals(((Contact) other).id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return name + " (" + relationship + ")";
    }
}
