# Project Report: Emergency SOS & Contact Alert Simulator
**A Severity-Driven, Priority-Queued Multi-Channel Emergency Dispatch System in Pure Java**

---

### Executive Overview & Metadata
* **Project Title:** Emergency SOS & Contact Alert Simulator
* **Course Reference:** Programming in Java (25CSE0202)
* **Architecture:** 5-Tier Layered Architecture (UI &rarr; Service &rarr; Notify &rarr; Storage &rarr; Model)
* **Tech Stack:** Pure Java 17+ (JDK standard libraries only; no third-party dependencies, Maven, or Gradle)
* **Persistence:** Atomically written, CSV-backed datastore (`data/contacts.csv`, `data/alerts.csv`, `data/notifications.csv`)
* **Test Verification:** 113 automated unit & integration assertions in `SelfTest.java` (100% pass rate)

---

## 1. Problem Statement & Motivation

During an acute crisis—such as a medical emergency, home intrusion, accident, or natural disaster—individuals experience extreme cognitive stress and physiological shock. In such conditions, standard smartphone operating procedures (unlocking the handset, launching the dialler, navigating contact lists, placing sequential phone calls, or drafting manual SMS messages) repeatedly break down. 

### Critical Gaps in Conventional Emergency Handling:
1. **Ad-Hoc, Arbitrary Dispatch:** Humans call contacts based on immediate emotional recall rather than operational capability (e.g., dialling an out-of-town relative before nearby neighbours or emergency paramedic services).
2. **Single-Channel Vulnerability:** If a placed voice call goes unanswered, the victim rarely has the composure or time to switch to SMS or email, leaving the alert stranded.
3. **Absence of Priority Triage:** Conventional alert apps treat a sprained limb and severe myocardial infarction with identical urgency, ignoring deadlines for survivability.
4. **Zero Auditability:** Post-incident investigations frequently suffer from lost context—lacking precise timestamps of who was notified, over which protocol, and who responded.

### The Engineering Solution:
The **Emergency SOS & Contact Alert Simulator** resolves these deficits through an automated, severity-driven console engine. When an incident is flagged, the system calculates a triage deadline, determines an escalation matrix across communication channels (Voice Call, SMS, Email), and immediately spins up concurrent worker threads to dispatch notifications to registered contacts in strict priority order, while enforcing a binary heap triage queue for first responders.

---

## 2. System Capabilities & Scope

The application implements six foundational capabilities:

| # | Feature Area | Technical Realization |
|---|---|---|
| **1** | **Contact Management** | Registration of primary and secondary contacts with full attributes (Name, Phone, Email, Relation, Priority 1–5, and Active/Paused state). Validation ensures format correctness and zero phone duplication via an indexed hash set. |
| **2** | **Incident Creation** | Guided capture of emergency events including severity classification (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`), physical/GPS location, and situation narrative. |
| **3** | **Severity & Policy Matrix** | Deterministic mapping between severity levels, allowed notification channels, and maximum acceptable response windows (from 5 minutes down to 4 hours). |
| **4** | **Simulated Multi-Channel Delivery** | Polymorphic dispatch across simulated Voice, SMS, and Email gateways with realistic network latency (15ms simulated transmission) and stochastic channel failure modeling (15% call drops, 8% SMS failures, 5% email bounces). |
| **5** | **Binary Heap Triage Queue** | Priority queue data structure that continuously places the most critical unhandled emergency at the head of the operational queue, irrespective of insertion order. |
| **6** | **Atomic Disk Persistence** | Write-ahead temporary file generation followed by atomic file renaming, ensuring zero data corruption during power loss or abrupt process exits. |

---

## 3. System Architecture & Component Design

The simulator adheres to a strict unidirectional five-layer architecture where upper layers depend upon lower abstractions, but lower layers possess zero awareness of UI or presentation logic.

```
+-------------------------------------------------------------+
|                      1. Presentation Layer                  |
|    Menu.java  |  Renderer.java  |  Table.java  | Style.java |
+-------------------------------------------------------------+
                               |
                               v
+-------------------------------------------------------------+
|                        2. Service Layer                     |
|         ContactService.java     |     AlertService.java     |
+-------------------------------------------------------------+
            |                                    |
            v                                    v
+--------------------------+       +--------------------------+
|     3. Storage Layer     |       |     4. Notify Layer      |
|  DataStore.java  Csv.java|       | NotificationEngine.java  |
+--------------------------+       | Call / Sms / EmailNotifier|
            |                      | OverdueWatcher.java      |
            |                      +--------------------------+
            v                                    |
+------------------------------------------------+------------+
|                       5. Domain Model                       |
|   SosAlert.java  |  Contact.java  |  Severity.java  | ...   |
+-------------------------------------------------------------+
```

### Layer Responsibilities:
1. **Presentation Layer (`sos.ui`, `sos.util`):** Handles ANSI terminal rendering, boxed tables, interactive prompts, and formatted dashboards. It never reads or writes disk files directly.
2. **Service Layer (`sos.service`):** Contains the core domain business logic. `AlertService` orchestrates triage queues and lifecycle mutations; `ContactService` validates business constraints.
3. **Notify Layer (`sos.notify`):** Encapsulates outbound communication simulations, thread worker management, and delivery matrix aggregation.
4. **Storage Layer (`sos.storage`):** Manages disk serialization, custom RFC-compliant CSV parsing, escaping, and atomic file swaps.
5. **Domain Model (`sos.model`):** Pure state objects (`SosAlert`, `Contact`, `Notification`) and enumerations (`Severity`, `AlertStatus`).

---

## 4. Object-Oriented Principles & Design Patterns

The codebase deliberately avoids monolithic branching (`switch`/`if-else` chains on channel types) in favour of classical design patterns.

### 4.1 The Template Method Pattern (`AbstractNotifier.java`)
To guarantee that outbound deliveries follow a uniform protocol (audit logging, timestamp generation, retry evaluation, and telemetry tracking), `AbstractNotifier` defines `deliver(...)` as a `final` method:

```java
public abstract class AbstractNotifier implements Notifier {
    // Final template method enforces operational algorithm sequence
    @Override
    public final Notification deliver(Contact contact, SosAlert alert) {
        double rate = failureRate(alert.getSeverity());
        boolean success = random.nextDouble() >= rate;
        String detail = success ? successDetail(contact, alert) : failureDetail(contact, alert);
        return new Notification(contact.getId(), contact.getName(), channel(), 
                                success ? "delivered" : "failed", detail, LocalDateTime.now());
    }

    // Abstract hooks implemented by concrete channels
    protected abstract String successDetail(Contact contact, SosAlert alert);
    protected abstract String failureDetail(Contact contact, SosAlert alert);
    protected abstract double baseFailureRate();
}
```
* **Inheritance & Abstraction:** `CallNotifier`, `SmsNotifier`, and `EmailNotifier` extend `AbstractNotifier` and implement only channel-specific payload strings and baseline failure probabilities.
* **Polymorphism:** The `NotificationEngine` stores notifiers inside a `Map<String, Notifier>` and dispatches through the `Notifier` interface. Adding a new channel (e.g., WhatsApp, Satellite SOS) requires writing one new class without modifying a single line of the dispatch engine.

---

## 5. Data Structures & Algorithmic Complexity

Rather than relying on generic lists for all tasks, collection types are chosen based on explicit Big-O access patterns and domain invariants:

| Collection & Type | Location | Asymptotic Complexity | Engineering Justification |
|---|---|---|---|
| `PriorityQueue<SosAlert>` | `AlertService.dispatchQueue` | **$O(\log n)$** insert/poll | The dispatch queue is physically implemented as a binary min-heap. Emergency responders must always extract the most critical unacknowledged alert in $O(\log n)$ time rather than executing an $O(n \log n)$ array sort on every query. |
| `HashMap<String, SosAlert>` | `AlertService.index` | **$O(1)$** average lookup | Direct access by alert ID (e.g., `SOS-20261124-001`) without linear scans over historical records. |
| `HashSet<String>` | `ContactService.phoneIndex` | **$O(1)$** duplicate check | Normalizes phone strings (stripping country prefixes and spaces) to immediately block duplicate entries upon registration. |
| `TreeSet<Contact>` | `ContactService.all()` | **$O(\log n)$** insertion | Produces a naturally sorted view of contacts ordered by priority tier (1 to 5) then alphabetical name via `Comparable<Contact>`. |
| `TreeMap<Severity, Integer>` | `AlertService.severityBreakdown()` | **$O(\log k)$** sorted order | Maintains an aggregated breakdown of incidents ordered strictly from highest severity (`CRITICAL`) down to lowest (`LOW`) without post-hoc sorting. |
| `int[4][3]` Array | `DeliveryMatrix` | **$O(1)$** random access | A fixed 2D grid cross-tabulating 4 severity levels against 3 channels, tracking attempts and confirmed deliveries. |

### The Mutable Heap Invariant Caveat:
A `PriorityQueue` guarantees only that its root (`peek()`) is the minimum element according to its `Comparator`. It is **not** an internally sorted list. Furthermore, if an alert's severity is mutated (e.g., escalating an incident from `MEDIUM` to `CRITICAL`), Java's `PriorityQueue` cannot detect in-place state changes, causing heap invariant corruption.
To counter this, `AlertService` implements a dedicated `rebuildQueue()` method:
```java
private void rebuildQueue() {
    PriorityQueue<SosAlert> fresh = new PriorityQueue<>(TRIAGE);
    for (SosAlert a : history) {
        if (a.getStatus() != AlertStatus.RESOLVED) {
            fresh.add(a);
        }
    }
    this.dispatchQueue = fresh;
}
```
This deliberate trade-off ensures that state updates remain 100% sound at all times.

---

## 6. Concurrency & Multithreading Architecture

Emergency alerting is inherently real-time. Serial delivery across 6 contacts over 3 channels (18 network calls) would introduce unacceptable latency during life-threatening crises.

### 6.1 Thread-per-Contact Dispatch with `join()` Synchronization
`NotificationEngine.dispatch(...)` spawns an asynchronous `DeliveryTask` (extending `Thread`) for each active contact:
```java
List<DeliveryTask> tasks = new ArrayList<>();
for (Contact contact : active) {
    DeliveryTask task = new DeliveryTask(contact, severity);
    tasks.add(task);
    task.start(); // Invokes run() on a dedicated worker thread
}

// Critical synchronization barrier:
for (DeliveryTask task : tasks) {
    task.join(); // Establishes happens-before memory visibility
}
```
* **Why `join()` is mandatory:** Calling `task.join()` halts the main dispatch thread until all child threads have terminated. This establishes a strict Java Memory Model *happens-before* relationship, ensuring that all log entries written by background workers are flushed and visible before the caller inspects the results.
* **Empirical Benchmark:** Parallel execution delivers a measured **2.3x speedup** across 6 contacts compared to single-threaded sequential execution.

### 6.2 The Demon Watcher (`OverdueWatcher.java`)
A background housekeeping thread runs as a **Daemon Thread** (`thread.setDaemon(true)`). It continuously monitors open alerts against their response deadlines. Because it is flagged as a daemon, it automatically terminates whenever the main application exits, preventing JVM hanging.

### 6.3 Concurrency Race Condition: Demonstration & Fix (`RaceDemo.java`)
To validate thread-safety under heavy contention, the project includes an interactive concurrency harness (`--race`):
* **The Experiment:** 10 concurrent threads each execute 2,000 increments on a shared `DeliveryLog` counter (Expected total = 20,000 updates).
* **Unsynchronized Run (The Bug):** Without locks, the non-atomic read-modify-write operation (`count = count + 1`) interleaves across CPU cores, resulting in lost updates (typically recording only 18,900 to 19,200 increments; ~1,000 lost updates).
* **Synchronized Run (The Fix):** Encapsulating the increment inside `synchronized(this)` guarantees mutual exclusion and memory visibility, consistently producing exactly 20,000 updates across 100% of test runs.

---

## 7. Exception Handling & Architectural Robustness

The system implements a clean boundary between checked and unchecked exceptions:

```
                  +-------------------+
                  |     Throwable     |
                  +-------------------+
                            |
                 +----------+----------+
                 |                     |
          +---------------+    +-------------------+
          |   Exception   |    |  RuntimeException |
          |   (Checked)   |    |    (Unchecked)    |
          +---------------+    +-------------------+
                 |                     |
     +-----------+-----------+         |
     |                       |         v
+-------------------------+ +-------------------------+ +-------------------------+
| InvalidContactException | |NoActiveContactsException| |  AlertNotFoundException |
| (Recoverable User Input)| |  (Empty Dispatch State) | |(Illegal State / Bug Ref)|
+-------------------------+ +-------------------------+ +-------------------------+
```

1. **Checked Exceptions (`InvalidContactException`):** Applied when invalid user input is detected (e.g., malformed email or telephone number). This forces the presentation layer to catch the error, alert the operator, and prompt for immediate correction without crashing.
2. **Unchecked Exceptions (`AlertNotFoundException`):** Applied when an invalid internal ID lookup occurs. This represents an illegal program state or internal logic flaw rather than normal runtime validation.
3. **Atomic File Swaps with `finally` Cleanup:** File persistence in `DataStore.java` writes records to a `.tmp` file before replacing the target CSV. A mandatory `finally` block guarantees that lingering `.tmp` files are erased even if disk writes fail midway.
4. **Multi-Catch Validation:** CSV parsing routines utilize multi-catch blocks (`catch (NumberFormatException | NullPointerException e)`) to cleanly funnel diverse string conversion faults into a single safe fallback value.

---

## 8. Verification, Test Results & Metrics

The project is verified using a native test runner (`SelfTest.java`) that requires zero external dependencies (no JUnit or TestNG jars):

### Automated Test Breakdown (113 Total Assertions)

```
======================================================================
TEST EXECUTION METRICS: 113 / 113 PASSED (0 FAILURES, 0 SKIPPED)
======================================================================
  Domain Model & Validation        : 17 assertions passed
  Contact Service & Duplicate Index: 18 assertions passed
  Alert Service & Priority Queue   : 26 assertions passed
  Notifier Polymorphism & Policies : 12 assertions passed
  Concurrency & Daemon Watcher     : 14 assertions passed
  CSV Persistence & Atomic Swaps   : 14 assertions passed
  String Pool & Memory Semantics   : 12 assertions passed
======================================================================
```

### Empirical Delivery Matrix (Scripted Demo Run)
```
+--------------+-------+-------+-------+-----------+
|   Severity   | CALL  |  SMS  | EMAIL | Row total |
+--------------+-------+-------+-------+-----------+
| CRITICAL     | 18/24 | 23/24 | 14/15 |        63 |
| HIGH         |  9/12 | 12/12 |   -   |        24 |
| MEDIUM       |   -   |   6/6 |   6/6 |        12 |
| LOW          |   -   |   4/4 |   -   |         4 |
+--------------+-------+-------+-------+-----------+
| Column total | 27/36 | 45/46 | 20/21 |    92/103 |
+--------------+-------+-------+-------+-----------+
Overall Delivery Success Rate: 89.3% (Simulated realistic drops)
```

---

## 9. Engineering Trade-offs & Limitations

Being transparent regarding architectural boundaries is an essential attribute of sound engineering:

1. **Simulated Telephony:** The system uses pseudo-random stochastic delay and drop models rather than actual Twilio or SendGrid API bindings. This allows full offline verification and reproducible test runs.
2. **Single-Process CSV Storage:** Concurrent processes writing to the same CSV files without operating-system-level file locks would encounter race conditions. A production evolution would transition the storage layer to JDBC/PostgreSQL.
3. **Immutable Incident Records:** Alerts cannot be deleted or demoted to lower severity levels; they can only be escalated or formally resolved with audit notes. This maintains an uncompromised chain of custody.

---

## 10. Conclusion & Future Roadmap

The Emergency SOS & Contact Alert Simulator demonstrates how foundational computer science principles—object-oriented polymorphism, binary min-heaps, thread synchronization, memory visibility, and custom exception hierarchies—combine to solve a high-stakes, real-world systems problem in pure Java.

### Planned Enhancements:
* **Gateway Pluggability:** Introducing real telephony connectors by simply adding a `TwilioSmsNotifier` implementing `Notifier` without altering engine internals.
* **Geofencing & Coordinate Resolution:** Incorporating GPS coordinates and reverse-geocoding for automated municipal dispatcher routing.
* **WebSocket / Web Dashboard:** Exposing `AlertService` via a lightweight HTTP micro-service to drive real-time dispatch map interfaces.
