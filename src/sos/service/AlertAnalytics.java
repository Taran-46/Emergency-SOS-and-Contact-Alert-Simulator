package sos.service;

import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;

import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Read-only reporting built with the Stream API.
 *
 * <p>Every method here is a pipeline: a source (the alert list), zero or more
 * intermediate operations ({@code filter}, {@code map}, {@code flatMap},
 * {@code sorted}, {@code limit}, {@code skip}, {@code distinct}) and one
 * terminal operation ({@code collect}, {@code count}, {@code max},
 * {@code summaryStatistics}).
 *
 * <p>Two properties are worth knowing for a viva:
 * <ul>
 *   <li><b>Laziness.</b> Intermediate operations do nothing until a terminal
 *       operation runs. A {@code filter} followed by {@code findFirst()} stops
 *       at the first match instead of scanning the whole list.</li>
 *   <li><b>No mutation.</b> A pipeline never changes the source list. The
 *       existing {@code AlertService} keeps owning mutation; this class only
 *       reads, which is why it can be static and stateless.</li>
 * </ul>
 *
 * <p>Method references ({@code SosAlert::getSeverity}) are used wherever the
 * lambda would only forward its argument, which is the idiomatic form.
 */
public final class AlertAnalytics {

    private AlertAnalytics() {
    }

    // ------------------------------------------------------------- counting

    /**
     * How many alerts of each severity.
     *
     * <p>The map factory is {@code EnumMap}, so the result iterates in the
     * enum's declared order and needs no sorting. Contrast this with
     * {@code AlertService.severityBreakdown()}, which uses a {@code TreeMap};
     * both give an ordered result, from opposite directions.
     */
    public static Map<Severity, Long> countBySeverity(List<SosAlert> alerts) {
        return alerts.stream()
                .collect(Collectors.groupingBy(
                        SosAlert::getSeverity,
                        () -> new EnumMap<>(Severity.class),
                        Collectors.counting()));
    }

    /** One-line severity summary, e.g. {@code "Critical=2, High=1"}. */
    public static String severitySummary(List<SosAlert> alerts) {
        return countBySeverity(alerts).entrySet().stream()
                .filter(entry -> entry.getValue() > 0)
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining(", "));
    }

    // -------------------------------------------------------------- delivery

    /**
     * Delivery success rate per channel, as a percentage.
     *
     * <p>{@code flatMap} is the key operation: one alert holds many
     * notifications, and the pipeline needs a single stream of notifications.
     * Flattening first means the grouping below sees a flat sequence.
     */
    public static Map<String, Double> deliveryRateByChannel(List<SosAlert> alerts) {
        return alerts.stream()
                .flatMap(alert -> alert.getNotifications().stream())
                .collect(Collectors.groupingBy(
                        Notification::getChannel,
                        TreeMap::new,
                        Collectors.averagingDouble(n -> n.isDelivered() ? 100.0 : 0.0)));
    }

    /** Attempts made per channel. */
    public static Map<String, Long> attemptsByChannel(List<SosAlert> alerts) {
        return alerts.stream()
                .flatMap(alert -> alert.getNotifications().stream())
                .collect(Collectors.groupingBy(
                        Notification::getChannel,
                        TreeMap::new,
                        Collectors.counting()));
    }

    /**
     * The channel with the most attempts.
     *
     * <p>Returns {@link Optional} rather than null, because an empty history
     * genuinely has no busiest channel and the caller should be made to say
     * what it does about that.
     */
    public static Optional<String> busiestChannel(List<SosAlert> alerts) {
        return attemptsByChannel(alerts).entrySet().stream()
                .max(Comparator.comparingLong(entry -> entry.getValue()))
                .map(Map.Entry::getKey);
    }

    /**
     * Distinct contact names reached on each channel.
     *
     * <p>Uses {@code mapping} + {@code toSet} inside the grouping, so the set is
     * built during the collection instead of afterwards. The inner collection is
     * a {@code Set}, which is what removes duplicates.
     */
    public static Map<String, Set<String>> contactsByChannel(List<SosAlert> alerts) {
        return alerts.stream()
                .flatMap(alert -> alert.getNotifications().stream())
                .collect(Collectors.groupingBy(
                        Notification::getChannel,
                        TreeMap::new,
                        Collectors.mapping(Notification::getContactName, Collectors.toSet())));
    }

    /** Total attempts across the whole history. */
    public static long totalAttempts(List<SosAlert> alerts) {
        return alerts.stream()
                .flatMap(alert -> alert.getNotifications().stream())
                .count();
    }

    // ------------------------------------------------------------ selection

    /** Open alerts with a severity at or above {@code minimum}, most urgent first. */
    public static List<SosAlert> openAtLeast(List<SosAlert> alerts, Severity minimum) {
        return alerts.stream()
                .filter(SosAlert::isOpen)
                .filter(alert -> alert.getSeverity().isAtLeast(minimum))
                .sorted(Comparator.comparing(SosAlert::getSeverity).reversed()
                        .thenComparing(SosAlert::getCreatedAt))
                .collect(Collectors.toList());
    }

    /**
     * Distinct locations, alphabetical, with blanks removed.
     *
     * <p>{@code distinct()} alone is not enough here: it compares with
     * {@code equals}, so {@code "sector 14"} and {@code "Sector 14"} would
     * both survive as different values. Collecting into a {@code TreeSet}
     * that carries a case-insensitive comparator removes the duplicates
     * <em>and</em> orders the result in one step.
     */
    public static List<String> distinctLocations(List<SosAlert> alerts) {
        return alerts.stream()
                .map(SosAlert::getLocation)
                .filter(location -> location != null && !location.isBlank())
                .collect(Collectors.toCollection(
                        () -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)))
                .stream()
                .collect(Collectors.toList());
    }

    /**
     * A window into the history: skip the first {@code skip} alerts, then take
     * up to {@code limit}. This is how a "page 2, size 5" view is built without
     * copying the list first.
     */
    public static List<SosAlert> window(List<SosAlert> alerts, int skip, int limit) {
        return alerts.stream()
                .skip(Math.max(0, skip))
                .limit(Math.max(0, limit))
                .collect(Collectors.toList());
    }

    // ---------------------------------------------------------- statistics

    /**
     * Response-time statistics, computed with a primitive stream.
     *
     * <p>{@code mapToDouble} unboxes the nullable {@code Long} from
     * {@code getResponseMinutes()}. Alerts that were never acknowledged are
     * filtered out first, because they have no response time to average.
     */
    public static DoubleSummaryStatistics responseTimes(List<SosAlert> alerts) {
        return alerts.stream()
                .filter(alert -> alert.getResponseMinutes() != null)
                .mapToDouble(SosAlert::getResponseMinutes)
                .summaryStatistics();
    }

    /** Alert ids joined with commas, newest first, capped at {@code limit}. */
    public static String recentIds(List<SosAlert> alerts, int limit) {
        return alerts.stream()
                .sorted(Comparator.comparing(SosAlert::getCreatedAt).reversed())
                .limit(Math.max(0, limit))
                .map(SosAlert::getId)
                .collect(Collectors.joining(", "));
    }
}
