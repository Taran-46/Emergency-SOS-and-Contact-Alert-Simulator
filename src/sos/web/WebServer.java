package sos.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import sos.exception.AlertNotFoundException;
import sos.exception.InvalidContactException;
import sos.model.Contact;
import sos.model.Notification;
import sos.model.Severity;
import sos.model.SosAlert;
import sos.notify.DeliveryMatrix;
import sos.service.AlertService;
import sos.service.ContactService;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Serves the dashboard and a small JSON API from the JDK's own HTTP server.
 *
 * <p>No framework and no dependency: {@code com.sun.net.httpserver} ships with
 * the JDK, so the browser front end adds nothing to install. The server binds
 * to the loopback address only, so the console is never reachable from the
 * network.
 *
 * <p>Concurrency: the HTTP handlers run on a small pool, but every read or
 * write of the services happens inside one monitor. The service classes were
 * written for a single-threaded console, and guarding them here keeps that
 * assumption true without rewriting them.
 */
public final class WebServer implements AutoCloseable {

    private final ContactService contacts;
    private final AlertService alerts;
    private final Path root;
    private final Object lock = new Object();
    private final CountDownLatch stopped = new CountDownLatch(1);

    private HttpServer server;
    private ExecutorService pool;
    private int port;

    public WebServer(ContactService contacts, AlertService alerts, Path root) {
        this.contacts = contacts;
        this.alerts = alerts;
        this.root = root.toAbsolutePath().normalize();
    }

    /**
     * Starts the server. When the preferred port is taken it falls back to an
     * ephemeral one, so a second copy of the app never fails to start.
     *
     * @return the port actually bound
     */
    public int start(int preferredPort) throws IOException {
        IOException lastFailure = null;
        int[] candidates = preferredPort == 0 ? new int[]{0} : new int[]{preferredPort, 0};
        for (int candidate : candidates) {
            try {
                server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), candidate), 0);
                lastFailure = null;
                break;
            } catch (IOException busy) {
                lastFailure = busy;
            }
        }
        if (server == null) {
            throw lastFailure == null ? new IOException("Could not bind a port") : lastFailure;
        }

        server.createContext("/", this::handle);
        pool = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "sos-web");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(pool);
        server.start();
        port = server.getAddress().getPort();
        return port;
    }

    public int port() {
        return port;
    }

    public String url() {
        return "http://127.0.0.1:" + port + "/";
    }

    /** Blocks until {@link #close()} is called. */
    public void await() throws InterruptedException {
        stopped.await();
    }

    @Override
    public void close() {
        if (server != null) {
            server.stop(0);
        }
        if (pool != null) {
            pool.shutdownNow();
        }
        stopped.countDown();
    }

    // ----------------------------------------------------------------- routing

    private void handle(HttpExchange exchange) {
        try {
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/api/")) {
                handleApi(exchange, path);
            } else {
                serveStatic(exchange, path);
            }
        } catch (Throwable failure) {
            try {
                send(exchange, 500, error(describe(failure)));
            } catch (IOException ignored) {
                // the browser has already gone away
            }
        } finally {
            exchange.close();
        }
    }

    private void handleApi(HttpExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);
        String[] parts = path.substring(1).split("/");

        if (parts.length == 2 && parts[1].equals("state")) {
            if (requireGet(exchange, method)) {
                send(exchange, 200, Json.write(snapshot()));
            }
            return;
        }
        if (parts.length == 2 && parts[1].equals("health")) {
            if (requireGet(exchange, method)) {
                send(exchange, 200, Json.write(Map.of("ok", true)));
            }
            return;
        }
        if (parts.length == 2 && parts[1].equals("alerts") && method.equals("POST")) {
            raiseAlert(exchange);
            return;
        }
        if (parts.length == 4 && parts[1].equals("alerts")) {
            if (!method.equals("POST")) {
                send(exchange, 405, error("Use POST for alert actions"));
                return;
            }
            reply(exchange, performAlertAction(parts[2], parts[3], readForm(exchange)));
            return;
        }
        if (parts.length == 2 && parts[1].equals("contacts") && method.equals("POST")) {
            addContact(exchange);
            return;
        }
        if (parts.length == 4 && parts[1].equals("contacts") && parts[3].equals("toggle")) {
            if (!method.equals("POST")) {
                send(exchange, 405, error("Use POST to toggle a contact"));
                return;
            }
            toggleContact(exchange, parts[2]);
            return;
        }
        if (parts.length == 3 && parts[1].equals("contacts") && method.equals("DELETE")) {
            removeContact(exchange, parts[2]);
            return;
        }
        send(exchange, 404, error("No such endpoint: " + path));
    }

    /** Returns false when the request was already answered with a 405. */
    private static boolean requireGet(HttpExchange exchange, String method) throws IOException {
        if (!method.equals("GET")) {
            send(exchange, 405, error("Use GET for this endpoint"));
            return false;
        }
        return true;
    }

    // ----------------------------------------------------------------- actions

    private void raiseAlert(HttpExchange exchange) throws IOException {
        Map<String, String> form = readForm(exchange);

        Severity severity;
        try {
            severity = Severity.fromLabel(value(form, "severity", "High"));
        } catch (IllegalArgumentException unknown) {
            send(exchange, 400, error("Unknown severity: " + form.get("severity")));
            return;
        }

        String location = value(form, "location", "").trim();
        String description = value(form, "description", "").trim();
        if (location.isEmpty()) {
            send(exchange, 400, error("A location is required"));
            return;
        }

        SosAlert created;
        synchronized (lock) {
            created = alerts.raise(severity, location, description);
            persistAlerts();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("id", created.getId());
        send(exchange, 201, Json.write(body));
    }

    private Reply performAlertAction(String id, String action, Map<String, String> form) {
        synchronized (lock) {
            SosAlert alert;
            try {
                alert = alerts.byId(id);
            } catch (AlertNotFoundException missing) {
                return new Reply(404, error("No alert with id " + id));
            }

            boolean changed = false;
            switch (action) {
                case "ack" -> {
                    alerts.acknowledge(alert, value(form, "who", "Operator"));
                    changed = true;
                }
                case "resolve" -> {
                    alerts.resolve(alert, value(form, "note", ""));
                    changed = true;
                }
                case "escalate" -> changed = alerts.escalate(alert);
                case "resend" -> {
                    alerts.resend(alert);
                    changed = true;
                }
                default -> {
                    return new Reply(404, error("Unknown action: " + action));
                }
            }
            if (changed) {
                persistAlerts();
            }

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("changed", changed);
            body.put("id", alert.getId());
            body.put("severity", alert.getSeverity().getLabel());
            body.put("status", alert.getStatus().name());
            return new Reply(200, Json.write(body));
        }
    }

    private void addContact(HttpExchange exchange) throws IOException {
        Map<String, String> form = readForm(exchange);
        Reply reply;
        synchronized (lock) {
            try {
                int priority = Integer.parseInt(value(form, "priority", "3"));
                Contact contact = contacts.add(
                        value(form, "name", ""),
                        value(form, "phone", ""),
                        value(form, "email", ""),
                        value(form, "relationship", ""),
                        priority);
                contacts.save();
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("ok", true);
                body.put("id", contact.getId());
                reply = new Reply(201, Json.write(body));
            } catch (NumberFormatException badNumber) {
                reply = new Reply(400, error("Priority must be a whole number"));
            } catch (InvalidContactException invalid) {
                reply = new Reply(400, error(invalid.getMessage()));
            } catch (IOException writeFailure) {
                reply = new Reply(500, error("Could not save the contact: " + writeFailure.getMessage()));
            }
        }
        reply(exchange, reply);
    }

    private void toggleContact(HttpExchange exchange, String id) throws IOException {
        Reply reply;
        synchronized (lock) {
            Contact contact = contacts.byId(id);
            if (contact == null) {
                reply = new Reply(404, error("No contact with id " + id));
            } else {
                contact.setActive(!contact.isActive());
                try {
                    contacts.save();
                } catch (IOException writeFailure) {
                    // the in-memory change still stands for this session
                    System.err.println("Could not save contacts: " + writeFailure.getMessage());
                }
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("ok", true);
                body.put("id", contact.getId());
                body.put("active", contact.isActive());
                reply = new Reply(200, Json.write(body));
            }
        }
        reply(exchange, reply);
    }

    private void removeContact(HttpExchange exchange, String id) throws IOException {
        Reply reply;
        synchronized (lock) {
            boolean removed = contacts.remove(id);
            if (!removed) {
                reply = new Reply(404, error("No contact with id " + id));
            } else {
                try {
                    contacts.save();
                } catch (IOException writeFailure) {
                    System.err.println("Could not save contacts: " + writeFailure.getMessage());
                }
                reply = new Reply(200, Json.write(Map.of("ok", true, "id", id)));
            }
        }
        reply(exchange, reply);
    }

    private void persistAlerts() {
        try {
            alerts.save();
        } catch (IOException writeFailure) {
            // The dashboard keeps working; the next save retries.
            System.err.println("Could not save alerts: " + writeFailure.getMessage());
        }
    }

    // ------------------------------------------------------------------ state

    /** The whole dashboard state, read under the service monitor. */
    public Map<String, Object> snapshot() {
        synchronized (lock) {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("now", LocalDateTime.now().toString());
            root.put("stats", statsJson());
            root.put("queue", alertList(alerts.queueSnapshot()));
            root.put("history", alertList(recent(alerts.all(), 30)));
            root.put("contacts", contactList(contacts.all()));
            root.put("matrix", matrixJson(alerts.deliveryMatrix()));

            Map<String, Object> severities = new LinkedHashMap<>();
            alerts.severityBreakdown().forEach((severity, count) -> severities.put(severity.getLabel(), count));
            root.put("severities", severities);
            return root;
        }
    }

    private Map<String, Object> statsJson() {
        AlertService.Stats stats = alerts.stats();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("total", stats.total());
        map.put("open", stats.open());
        map.put("acknowledged", stats.acknowledged());
        map.put("resolved", stats.resolved());
        map.put("criticalOpen", stats.criticalOpen());
        map.put("overdue", stats.overdue());
        map.put("deliveryRate", Math.round(stats.deliveryRate() * 10) / 10.0);
        map.put("avgResponseMinutes", Math.round(stats.avgResponseMinutes() * 10) / 10.0);
        return map;
    }

    private static List<SosAlert> recent(List<SosAlert> alerts, int limit) {
        List<SosAlert> slice = new ArrayList<>();
        for (int i = 0; i < alerts.size() && i < limit; i++) {
            slice.add(alerts.get(i));
        }
        return slice;
    }

    private static List<Object> alertList(List<SosAlert> alerts) {
        List<Object> list = new ArrayList<>(alerts.size());
        for (SosAlert alert : alerts) {
            list.add(alertJson(alert));
        }
        return list;
    }

    private static Map<String, Object> alertJson(SosAlert alert) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", alert.getId());
        map.put("severity", alert.getSeverity().getLabel());
        map.put("level", alert.getSeverity().getLevel());
        map.put("window", alert.getSeverity().getResponseWindowMinutes());
        map.put("status", alert.getStatus().name());
        map.put("statusLabel", alert.getStatus().getLabel());
        map.put("location", alert.getLocation());
        map.put("description", alert.getDescription());
        map.put("createdAt", alert.getCreatedAt().toString());
        map.put("ageMinutes", alert.getAgeMinutes());
        map.put("overdue", alert.isOverdue());
        map.put("responseMinutes", alert.getResponseMinutes());
        map.put("timeline", new ArrayList<Object>(alert.getTimeline()));
        map.put("notifications", notificationList(alert.getNotifications()));
        return map;
    }

    private static List<Object> notificationList(List<Notification> notifications) {
        List<Object> list = new ArrayList<>(notifications.size());
        for (Notification notification : notifications) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("channel", notification.getChannel());
            map.put("contact", notification.getContactName());
            map.put("status", notification.getStatus().name());
            map.put("statusLabel", notification.getStatus().getLabel());
            map.put("sentAt", notification.getSentAt().toString());
            map.put("detail", notification.getDetail());
            list.add(map);
        }
        return list;
    }

    private static List<Object> contactList(List<Contact> contacts) {
        List<Object> list = new ArrayList<>(contacts.size());
        for (Contact contact : contacts) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", contact.getId());
            map.put("name", contact.getName());
            map.put("phone", contact.getPhone());
            map.put("email", contact.getEmail());
            map.put("relationship", contact.getRelationship());
            map.put("priority", contact.getPriority());
            map.put("active", contact.isActive());
            list.add(map);
        }
        return list;
    }

    private static Map<String, Object> matrixJson(DeliveryMatrix matrix) {
        Map<String, Object> map = new LinkedHashMap<>();

        List<Object> channels = new ArrayList<>();
        for (int column = 0; column < matrix.columnCount(); column++) {
            channels.add(matrix.channelAt(column));
        }
        map.put("channels", channels);

        List<Object> rows = new ArrayList<>();
        for (int row = 0; row < matrix.rowCount(); row++) {
            Map<String, Object> rowMap = new LinkedHashMap<>();
            rowMap.put("severity", matrix.severityAt(row).getLabel());

            List<Object> cells = new ArrayList<>();
            for (int column = 0; column < matrix.columnCount(); column++) {
                Map<String, Object> cell = new LinkedHashMap<>();
                cell.put("attempts", matrix.attemptCount(row, column));
                cell.put("delivered", matrix.deliveredCount(row, column));
                cell.put("rate", Math.round(matrix.successRate(row, column)));
                cells.add(cell);
            }
            rowMap.put("cells", cells);
            rowMap.put("total", matrix.rowTotal(row));
            rows.add(rowMap);
        }
        map.put("rows", rows);

        List<Object> columnTotals = new ArrayList<>();
        for (int column = 0; column < matrix.columnCount(); column++) {
            columnTotals.add(matrix.columnTotal(column));
        }
        map.put("columnTotals", columnTotals);
        map.put("grandTotal", matrix.grandTotal());
        return map;
    }

    // --------------------------------------------------------------- static

    private void serveStatic(HttpExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);
        if (!method.equals("GET") && !method.equals("HEAD")) {
            send(exchange, 405, error("Only GET is supported here"));
            return;
        }

        String relative = path.equals("/") ? "index.html" : path.substring(1);
        Path file = root.resolve(relative).normalize();
        if (!file.startsWith(root)) {
            send(exchange, 403, error("Forbidden"));
            return;
        }
        if (!Files.isRegularFile(file)) {
            send(exchange, 404, error("Not found: " + path));
            return;
        }

        byte[] bytes = Files.readAllBytes(file);
        exchange.getResponseHeaders().set("Content-Type", contentType(file.getFileName().toString()));
        exchange.getResponseHeaders().set("Cache-Control", "no-store");

        if (method.equals("HEAD")) {
            exchange.sendResponseHeaders(200, -1);
            return;
        }
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String contentType(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (lower.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (lower.endsWith(".js")) {
            return "text/javascript; charset=utf-8";
        }
        if (lower.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".ico")) {
            return "image/x-icon";
        }
        return "application/octet-stream";
    }

    // ---------------------------------------------------------------- plumbing

    private record Reply(int status, String body) {
    }

    private static void reply(HttpExchange exchange, Reply reply) throws IOException {
        send(exchange, reply.status(), reply.body());
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String error(String message) {
        return Json.write(Map.of("error", message == null ? "Unknown error" : message));
    }

    private static String describe(Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    private static String value(Map<String, String> form, String key, String fallback) {
        String value = form.get(key);
        return value == null ? fallback : value;
    }

    private static Map<String, String> readForm(HttpExchange exchange) throws IOException {
        Map<String, String> form = new HashMap<>();
        byte[] raw = exchange.getRequestBody().readAllBytes();
        if (raw.length == 0) {
            return form;
        }
        String body = new String(raw, StandardCharsets.UTF_8);
        for (String pair : body.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int equals = pair.indexOf('=');
            String key = equals < 0 ? pair : pair.substring(0, equals);
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            form.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return form;
    }
}