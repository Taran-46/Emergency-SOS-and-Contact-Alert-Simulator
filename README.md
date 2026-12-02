# Emergency SOS & Contact Alert Simulator

A console-based emergency notification system in pure Java. It registers
emergency contacts, raises SOS alerts with severity levels, simulates notifying
contacts over call/SMS/email, keeps a searchable alert history, and always
serves the most critical open alert first.

No external libraries, no build tool and no database: `javac` and the JDK are
enough. Data is stored in three CSV files under `data/`.

---

## Requirements

| | |
|---|---|
| Language | Java 17 or newer (tested on Java 26) |
| Libraries | none - JDK only |
| Build | plain `javac`, or `run.bat` / `run.sh` |
| Storage | CSV files in `data/` |

---

## Running it

**Windows**

```bat
run.bat
```

**Linux / macOS**

```bash
chmod +x run.sh
./run.sh
```

**By hand**

```bat
javac -encoding UTF-8 -d out src\sos\*.java src\sos\*\\*.java
java -cp out sos.Main
```

### Command line options

| Option | Effect |
|---|---|
| *(none)* | Interactive menu |
| `--demo` | Scripted 10-step walkthrough, then exits. Best for a viva. |
| `--race` | Concurrency demo: shows a race condition, then the fix |
| `--reset` | Delete saved data before starting |
| `--no-color` | Disable ANSI colours (for logs or old terminals) |

### Tests

```bat
test.bat
```

Runs 113 assertions. Exits with code 1 on failure, so it works in CI.

---

## How the requirements are met

| Requirement | Where | How |
|---|---|---|
| Register emergency contacts | `ContactService`, menu 4 | Add / edit / remove / pause / search, with checked validation |
| Create an SOS alert | `AlertService.raise()`, menu 1 | Severity, location and description; dispatched on worker threads |
| Assign severity levels | `Severity` enum | `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`, each with a response window and channel policy |
| Notify contacts through simulated notifications | `notify` package | Polymorphic `Notifier` per channel, with realistic failure rates |
| Maintain alert history | `DataStore`, menu 3 | CSV persistence that reloads on start; filter by status or severity |
| Prioritize critical alerts | `AlertService` (`PriorityQueue`), menu 2 | A binary heap ordered by status, then severity, then age |

---

## Mapping to the course syllabus

This section exists so the implementation can be defended lecture by lecture.

### Lectures 1-5: OOP

| Concept | Where |
|---|---|
| Classes, objects, methods | every class in `model/` and `service/` |
| Constructors (including overloads) | `NotificationEngine()` / `NotificationEngine(Random, DeliveryLog)`; `DeliveryLog()` / `DeliveryLog(boolean)` |
| `this` | constructor and setter assignments throughout `Contact`, `SosAlert` |
| `static` | `Channels.ALL`, `Contact.MIN_PRIORITY`, `Severity.fromLabel()`, `Text.isValidPhone()` |
| **Inheritance** | `AbstractNotifier` -> `CallNotifier` / `SmsNotifier` / `EmailNotifier` |
| **Abstraction** | `AbstractNotifier` is abstract with three abstract hooks; cannot be instantiated |
| **Interfaces** | `Notifier` (delivery contract), `OverdueWatcher.AlertSource`, `Runnable` |
| **Polymorphism** | `NotificationEngine` calls `notifier.deliver(...)` through the interface, so the concrete class decides the behaviour. Adding a channel needs no engine change. |
| Overriding | each subclass implements `successDetail`, `failureDetail`, `baseFailureRate`; `failureRate` may be overridden |
| `final` methods | `AbstractNotifier.deliver()` is final so the delivery sequence cannot be broken by a subclass |

The template-method pattern in `AbstractNotifier` is the single best thing to
explain: `deliver()` is final and fixes the order of operations, while the
subclasses fill in only the channel-specific parts.

### Lectures 6-9: arrays, strings, wrappers

| Concept | Where |
|---|---|
| **Multi-dimensional array** | `DeliveryMatrix` holds `int[][] attempts` and `int[][] delivered`, a 4x3 grid of severity by channel, printed as a table |
| String immutability | `demote()`/replace calls never mutate; `SelfTest` asserts `replace` returns a new value |
| String pool | `SelfTest.testStringSemantics()` proves literals share one object, `new String` does not, and `intern()` rejoins the pool |
| Comparison | `equals` vs `==` both demonstrated and asserted |
| Search / manipulation | `contains`, `startsWith`, `substring`, `replaceAll`, `trim`, `toLowerCase` |
| Formatting | `String.format` in id generation and the dashboard |
| `StringBuilder` | `Csv.join`, `Csv.parse`, `Table.render` |
| `StringBuffer` | not used — see the note below on why `StringBuilder` was chosen throughout |
| **Wrapper classes** | `Integer.parseInt`, `Integer.valueOf`, `Integer.compare`, `Long` for response minutes, autoboxing into `Map<Severity,Integer>` |

### Lectures 10-12: exceptions

| Concept | Where |
|---|---|
| Checked exceptions | `InvalidContactException`, `NoActiveContactsException` |
| Unchecked exceptions | `AlertNotFoundException`, `IllegalArgumentException` in `Severity.fromLabel` |
| Custom exceptions | all three above, in `sos.exception` |
| `throw` / `throws` | `ContactService.add()` throws; `AlertService.load()` declares `throws IOException` |
| **`finally`** | `DataStore.write()` always deletes the temp file, success or failure |
| **Multi-catch** | `Csv.toInt()` catches `NumberFormatException | NullPointerException` |
| try / catch | the UI boundary catches exceptions and prints a message |

Why the split is deliberate: a bad phone number is user input the caller can
retry, so it is checked. A missing alert id is a state error, so it is
unchecked. That is the standard rule and worth saying out loud.

### Lectures 16-25: collections

| Collection | Where | Why |
|---|---|---|
| `ArrayList` | history, notification lists | append-heavy, indexed reads |
| **`PriorityQueue`** | `AlertService.dispatchQueue` | the dispatch queue *is* a heap: O(log n) insert and extract-min |
| **`HashMap`** | `AlertService.index` | O(1) alert lookup by id instead of an O(n) scan |
| **`HashSet`** | `ContactService.phoneIndex` | O(1) duplicate phone detection |
| **`TreeSet`** | `ContactService.all()` | priority-sorted contact view, ordering supplied by `Comparable` |
| **`TreeMap`** | `AlertService.severityBreakdown()` | severity tally already ordered by a `Comparator`, no sort needed |
| `LinkedHashMap` | `NotificationEngine.notifiers`, CSV grouping | stable iteration order for display |
| `Comparable` | `Contact`, `SosAlert` | natural ordering |
| `Comparator` | `AlertService.TRIAGE`, `URGENCY_ORDER` | explicit triage policy |
| **2D array** | `DeliveryMatrix` | severity by channel grid |

The subtle point worth raising: a `PriorityQueue` only guarantees its **head**
is the smallest element; it is not internally sorted. And because severity is
mutable, escalating an alert that is already inside the heap breaks the heap
invariant, so `rebuildQueue()` is called after every mutation. Knowing that
caveat is worth more than using the class.

### Lectures 26-31: threads

| Concept | Where |
|---|---|
| `Thread` and `Runnable` | `NotificationEngine.DeliveryTask extends Thread`; `RaceDemo.Worker implements Runnable`; `OverdueWatcher implements Runnable` |
| `start()` vs `run()` | `task.start()` is called, never `run()`, so work happens on a new thread |
| `sleep()` | `DeliveryTask.run()` sleeps 15ms to simulate network latency |
| **`join()`** | `dispatch()` joins every worker before reading results |
| `interrupt()` | the interrupted flag is restored and the task returns early |
| Thread names | `deliver-C1`, `worker-0`, `overdue-watcher` for readable traces |
| **Daemon thread** | the `OverdueWatcher` thread is daemon, so it never keeps the JVM alive |
| Thread lifecycle | `NEW` on construction, `RUNNABLE` after `start()`, `TERMINATED` after `run()` returns |
| **Race condition** | `DeliveryLog` with `synchronize=false` loses updates |
| **Critical section + `synchronized`** | the same counter under `synchronized (this)` is exact |
| `volatile` | `OverdueWatcher.running` is volatile so `stop()` is visible to the watcher thread |
| Atomicity and visibility | explained in the `--race` output: the monitor gives both |

Run `--race` and the demo explains itself: 20 000 expected updates, a few
hundred to a few thousand lost without the lock (the exact number changes every
run, which is the point), and zero lost with it.

---

## The severity model

| Severity | Channels used | Response window |
|---|---|---|
| `CRITICAL` | CALL + SMS + EMAIL | 5 min |
| `HIGH` | CALL + SMS | 15 min |
| `MEDIUM` | SMS + EMAIL | 60 min |
| `LOW` | SMS | 240 min |

Channels adapt to what a contact actually has: no phone falls back to email.

Simulated failure rates: calls 15%, SMS 8%, email 5%, halved for critical
alerts. Deliberate, so the demo shows partial delivery and retries. Change the
constants in `CallNotifier` / `SmsNotifier` / `EmailNotifier` if you want a
clean run for a presentation.

### Triage order

1. Alerts nobody has acknowledged (`OPEN`) come before acknowledged ones.
2. Within a status, the higher severity wins.
3. Within the same severity, the older alert wins.

So a `LOW` alert raised after a `CRITICAL` one still sits below it in the heap.

---

## Project layout

```
src/sos/
  Main.java                  entry point, argument parsing, wiring, watcher startup
  Demo.java                  scripted walkthrough for --demo
  RaceDemo.java              concurrency demonstration for --race
  SelfTest.java              113 assertions, no JUnit
  exception/
    InvalidContactException.java   checked - bad user input
    AlertNotFoundException.java    unchecked - unknown id
    NoActiveContactsException.java checked - nobody to notify
  model/
    Severity.java            levels, windows, upgrade rules
    AlertStatus.java         OPEN / ACKNOWLEDGED / RESOLVED
    Contact.java             contact record, Comparable by priority then name
    Notification.java        one delivery attempt
    SosAlert.java            an alert plus timeline and notifications
  notify/
    Notifier.java            the delivery interface
    AbstractNotifier.java    abstract base, final deliver(), template method
    CallNotifier.java        subclass, CALL
    SmsNotifier.java         subclass, SMS
    EmailNotifier.java       subclass, EMAIL
    Channels.java            channel constants and column order
    NotificationEngine.java  thread-per-contact dispatch over the interface
    DeliveryLog.java         shared counter, synchronized or not (race demo)
    DeliveryMatrix.java      the int[][] severity-by-channel grid
    OverdueWatcher.java      daemon Runnable polling for overdue alerts
  service/
    ContactService.java      registry, HashSet dedupe, TreeSet view, checked validation
    AlertService.java        PriorityQueue queue, HashMap index, TreeMap stats
  storage/
    DataStore.java           CSV load/save, finally-guarded atomic writes
    Csv.java                 quoting, escaping, multi-catch integer parsing
  ui/
    Menu.java                the interactive menus
    Renderer.java            tables, alert cards, dashboard, delivery matrix
  util/
    Console.java             input with validation and EOF handling
    Table.java               aligned console tables
    Text.java                formatting, phone/email validation
    Style.java               optional ANSI colour
data/
  contacts.csv               created on first run
  alerts.csv
  notifications.csv
```

---

## Data files

Plain CSV, one row per record, first line is a header. Written to a temp file,
then moved into place. The temp file is removed in a `finally` block, so a
failed write never leaves junk behind.

```
contacts.csv:      id,name,phone,email,relationship,priority,active
alerts.csv:        id,severity,status,createdAt,acknowledgedAt,resolvedAt,location,description
notifications.csv: alertId,contactId,contactName,channel,status,sentAt,detail
```

Commas, quotes and newlines inside a field are quoted and escaped, so
`Loc, with comma` round-trips correctly. Delete the `data` folder or run
`--reset` to start over. A first run seeds six demo contacts.

---

## Walkthrough for a demo or viva

1. `run.bat --demo` to show the whole flow, including the delivery matrix.
2. `run.bat --race` to show the race condition and its fix.
3. Then `run.bat` live:
   - Menu 4: add a contact, then try a bad phone number to show the checked
     exception, then try a duplicate number to show the `HashSet` check.
   - Menu 1: raise a `CRITICAL` alert; point out the workers, the three
     channels per contact, and the timeline.
   - Menu 1 again: raise a `LOW` alert.
   - Menu 2: the critical alert is the heap head despite being raised first.
     Acknowledge it and show that the acknowledged alert yields.
   - Menu 3: try an unknown id to show `AlertNotFoundException` handled cleanly.
   - Menu 5: the severity-by-channel grid, straight out of the `int[][]`.
   - Restart to prove persistence.

### Questions you should be able to answer

- **Why `PriorityQueue` and not a sorted `ArrayList`?** Insert and extract are
  O(log n) rather than O(n log n) re-sort. And the queue is read far more often
  than it is mutated.
- **Does `PriorityQueue` keep everything sorted?** No, only the head is
  guaranteed. Iteration order is unspecified, which is why `queueSnapshot()`
  drains a copy to produce a display order.
- **You mutate severity after enqueueing - is that safe?** No, it breaks the
  heap invariant, which is why `rebuildQueue()` runs after every mutation. That
  is the honest trade-off in this design.
- **Why is `InvalidContactException` checked but `AlertNotFoundException`
  unchecked?** Retryable user input versus a state error. The caller can fix the
  first, not the second.
- **Why threads for notification?** One slow channel should not delay everyone
  else. Measured ~2.3x speedup on six contacts.
- **Why does `join()` matter?** Without it the caller could read results while a
  worker is still writing. `join()` gives a happens-before edge.
- **Is `synchronized` enough, or do you need `volatile` too?** For the counter,
  `synchronized` gives both atomicity and visibility. `volatile` alone would
  give visibility but not atomicity, which is why `volatile` is used only for
  the watcher's stop flag.
- **Why `StringBuilder` and not `StringBuffer`?** `StringBuffer` is the
  synchronized version, and every builder here is a local variable inside one
  method (`Csv.join`, `Csv.parse`, `Table.render`, `AbstractNotifier.mask`).
  A local builder cannot be shared between threads, so the lock would buy
  nothing and cost throughput. `StringBuffer` is the right choice only when the
  same builder instance is reachable from several threads.

---

## Known limits

- Delivery is simulated; nothing is dialled or sent.
- Contacts are notified in priority order, capped at 12 per alert so the
  console stays readable.
- Severity escalates up to `CRITICAL` but never downgrades; a mistaken alert
  should be resolved with a note.
- Response windows are measured from creation time and re-evaluated on each
  render, so a long session keeps flagging correctly.
- The overdue watcher prints nothing to the console by default (a background
  thread writing mid-menu would garble the display); it records into
  `flagged()` for inspection. Menu 5 shows overdue alerts on demand.
- Concurrent editing of the CSV files from two running instances is not
  guarded; this is a single-user console tool.
