package sos.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.ListIterator;

/**
 * One page of a larger list.
 *
 * <p>This is the project's own generic type: {@code T} is the element type, so
 * the same class pages contacts, alerts or notifications with no cast and no
 * duplicated code. Using it looks like:
 *
 * <pre>
 *   Page&lt;Contact&gt; page = Page.of(contacts.all(), 2, 5);
 *   for (Contact c : page.content()) { ... }
 * </pre>
 *
 * <p>The static factory takes {@code List<? extends T>}, a bounded wildcard.
 * That means a {@code List<Contact>} can be paged into a {@code Page<Contact>}
 * even though the list could be passed in as a subtype of T, which a plain
 * {@code List<T>} parameter could not accept.
 *
 * <p>The slice is taken with a {@link ListIterator} rather than repeated
 * {@code get(i)} calls, so paging works on any {@code List} in a single pass
 * and does not assume constant-time random access.
 */
public final class Page<T> {

    private final List<T> content;
    private final int pageNumber;
    private final int pageSize;
    private final int totalItems;
    private final int totalPages;

    private Page(List<T> content, int pageNumber, int pageSize, int totalItems, int totalPages) {
        this.content = content;
        this.pageNumber = pageNumber;
        this.pageSize = pageSize;
        this.totalItems = totalItems;
        this.totalPages = totalPages;
    }

    /**
     * Slices {@code source} into a page. Page numbers are 1-based and are
     * clamped to the valid range, so asking for page 99 of a 2-page list
     * returns the last page instead of an empty one.
     *
     * @throws IllegalArgumentException if the list is null or the size is below 1
     */
    public static <T> Page<T> of(List<? extends T> source, int pageNumber, int pageSize) {
        if (source == null) {
            throw new IllegalArgumentException("a source list is required");
        }
        if (pageSize < 1) {
            throw new IllegalArgumentException("page size must be at least 1, got: " + pageSize);
        }

        int total = source.size();
        int totalPages = Math.max(1, (total + pageSize - 1) / pageSize);
        int wanted = Math.min(Math.max(1, pageNumber), totalPages);

        int from = (wanted - 1) * pageSize;
        int to = Math.min(from + pageSize, total);

        List<T> slice = new ArrayList<>(Math.max(0, to - from));
        ListIterator<? extends T> iterator = source.listIterator();
        int index = 0;
        while (iterator.hasNext() && index < to) {
            T value = iterator.next();
            if (index >= from) {
                slice.add(value);
            }
            index++;
        }
        return new Page<>(Collections.unmodifiableList(slice), wanted, pageSize, total, totalPages);
    }

    /** Elements on this page. Immutable. */
    public List<T> content() {
        return content;
    }

    /** 1-based index of this page. */
    public int pageNumber() {
        return pageNumber;
    }

    public int pageSize() {
        return pageSize;
    }

    public int totalItems() {
        return totalItems;
    }

    public int totalPages() {
        return totalPages;
    }

    /** 1-based position of the first element on this page, or 0 when empty. */
    public int from() {
        return content.isEmpty() ? 0 : (pageNumber - 1) * pageSize + 1;
    }

    /** 1-based position of the last element on this page, or 0 when empty. */
    public int to() {
        return content.isEmpty() ? 0 : from() + content.size() - 1;
    }

    public boolean hasNext() {
        return pageNumber < totalPages;
    }

    public boolean hasPrevious() {
        return pageNumber > 1;
    }

    public boolean isEmpty() {
        return content.isEmpty();
    }

    @Override
    public String toString() {
        return "Page " + pageNumber + " of " + totalPages
                + " (items " + from() + "-" + to() + " of " + totalItems + ")";
    }
}
