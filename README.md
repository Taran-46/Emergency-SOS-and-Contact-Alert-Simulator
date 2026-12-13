# Emergency SOS & Contact Alert Simulator

A console-based emergency notification system in pure Java. It registers
emergency contacts, raises SOS alerts with severity levels, simulates notifying
contacts over call/SMS/email, keeps a searchable alert history, and always
serves the most critical open alert first.

No external libraries, no build tool and no server: `javac` and the JDK are
enough. Data is stored in three CSV files under `data/`, with an optional
embedded-database mode (`--jdbc`) that needs no installation. A browser
dashboard (`--web`) is served by the JDK's own HTTP server, so the front end
adds no dependency either.

---

## Requirements

| | |
|---|---|
| Language | Java 17 or newer (tested on Java 26) |
| Libraries | none - JDK only. `lib/h2.jar` is used only for the optional `--jdbc` mode |
| Build | plain `javac`, or `run.bat` / `run.sh` |
| Storage | CSV files in `data/`, or an embedded H2 database with `--jdbc` |
| Front end | console menu, or a browser dashboard with `--web` |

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
| `--advanced` | JDBC, producer-consumer, streams and paging walkthrough |
| `--race` | Concurrency demo: shows a race condition, then the fix |
| `--web` | Browser dashboard on `http://127.0.0.1:8080` |
| `--port N` | Use a different port for `--web` |
| `--jdbc` | Persist to the embedded H2 database instead of CSV |
| `--reset` | Delete saved data before starting |
| `--no-color` | Disable ANSI colours (for logs or old terminals) |

### Tests

```bat
test.bat
```

Runs 231 assertions. Exits with code 1 on failure, so it works in CI.

### Database mode (`--jdbc`)

The optional JDBC layer stores the same three entities in a real relational
database. It uses **embedded H2** (`lib/h2.jar`), so there is no server to
install, no port to open and no password to remember:

```bat
run.bat --jdbc
```

The database file is `data/sosdb.mv.db`. On the first `--jdbc` run, if the
database is empty, the existing CSV files are imported into it once. After that
the **database is the only writer**: every alert, contact and notification is
saved straight to it, and the CSV files are left alone. Switching back to the
default mode therefore goes back to the CSV files, unchanged — the two backends
are independent, and each one is authoritative in its own mode.

If the jar is missing, the database is locked, or a read fails, the application
prints why and falls back to CSV — persistence is never allowed to stop the
simulator from starting.

The choice lives in one place. `Store` is the interface the services hold;
`DataStore` implements it with CSV files and `JdbcBackedStore` implements it with
JDBC, translating `SQLException` into `IOException` at that boundary. `Main`
picks the implementation *before* the services are built, so neither the console
nor the dashboard can tell which one is active.

### Browser dashboard (`--web`)

The same service layer has a second front end:

```bat
run.bat --web
```

It opens `http://127.0.0.1:8080` and shows the triage queue, the contact roster,
the delivery matrix and the history. Acknowledge, escalate, resolve and raise
all work from the page.

![The dashboard](docs/dashboard.png)

The server is `com.sun.net.httpserver`, which ships with the JDK, bound to the
**loopback address only** — the dashboard is never reachable from the network.
The front end is five hand-written files (`web/index.html`, `web/app.js`,
`web/sos.html`, `web/sos.js`, `web/styles.css`) with no framework and no build
step. The browser polls `GET /api/state` every 2.5 seconds and posts
form-encoded commands back:

| Endpoint | Method | Does |
|---|---|---|
| `/api/state` | GET | The whole board as JSON: stats, queue, history, contacts, matrix |
| `/api/alerts` | POST | Raise an alert (`severity`, `location`, `description`) |
| `/api/alerts/{id}/ack` | POST | Acknowledge |
| `/api/alerts/{id}/escalate` | POST | Raise severity one step |
| `/api/alerts/{id}/resolve` | POST | Resolve with a note |
| `/api/contacts/{id}/toggle` | POST | Pause or resume a contact |

Two details worth raising in a viva. **Thread safety:** the handlers run on a
pool, but the services were written for a single-threaded console, so every
read and write passes through one monitor. **No JSON library:** `Json` writes
the responses by hand, and requests arrive form-encoded, which the JDK already
knows how to decode, so there is no parser to get wrong.

### Patient view (`/sos.html`)

The dashboard is the operator's board; it is a poor screen for the person having
the emergency. The same server also serves a deliberately minimal patient page:

| | Operator (`/`) | Patient (`/sos.html`) |
|---|---|---|
| Purpose | Triage the whole board | Raise one alert |
| Decisions | Severity, queue, escalation | One button |
| Default severity | High | **Critical** — fail safe, not fail quiet |
| After acting | Keep working the queue | Status, deliveries, and a cancel |

It uses the same API, so there is no second back end and no second set of rules.
After sending, the page shows the reference, the response window counting down,
and every delivery attempt by contact and channel — then offers "I'm safe" to
resolve the alert. A link of the form `/sos.html?id=SOS-…` opens straight onto
that status, which is useful as a bookmark.

Adding the page needed **no new Java route**: the static handler already serves
anything under `web/`. The only server-side change was printing both addresses
on startup.

![The patient view](docs/patient-view.png)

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
| **`ArrayDeque`** | `DeliveryQueue.items` | FIFO queue for producer-consumer: array-backed, no per-node allocation |
| **`TreeSet` + `Comparator`** | `AlertAnalytics.distinctLocations` | case-insensitive distinct *and* ordering in one collector |
| `Comparable` | `Contact`, `SosAlert` | natural ordering |
| `Comparator` | `AlertService.TRIAGE`, `URGENCY_ORDER` | explicit triage policy |
| **2D array** | `DeliveryMatrix` | severity by channel grid |
| **`Iterator` / `ListIterator`** | `Page.of()`, `AdvancedDemo` ListIterator walk | single-pass paging, and a reversible walk with index reporting |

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

### Inter-thread communication: `wait()` / `notifyAll()`

`DeliveryQueue` is a bounded producer-consumer queue built on a plain monitor,
with no `java.util.concurrent` types, so the coordination is visible:

| Element | Why it is there |
|---|---|
| `synchronized (lock)` | you cannot `wait()` without owning the monitor |
| `while (full) lock.wait()` | the condition is **re-checked** after waking, because a wakeup may be spurious or the slot may have been taken by another producer |
| `lock.notifyAll()` after every add/remove | both producers and consumers wait on the same monitor; `notify()` could wake the wrong side and deadlock |
| `close()` | sets a flag and calls `notifyAll()`, so no thread is left blocked forever |

Run `--advanced` to see the observed peak occupancy (never above capacity) and
how often each side had to block.

### Streams and lambdas

`AlertAnalytics` is read-only reporting built from Stream API pipelines:
`filter`, `map`, `flatMap`, `distinct`, `sorted`, `skip`, `limit`, and terminal
operations `collect`, `count`, `max`, `summaryStatistics`. Collectors used:
`groupingBy` (with an `EnumMap` and a `TreeMap` factory), `counting`,
`averagingDouble`, `mapping`/`toSet`, `joining`, and `toCollection` into a
`TreeSet` with a case-insensitive `Comparator`.

The two points worth making out loud: intermediate operations are **lazy**, so
`filter(...).findFirst()` stops at the first match; and a pipeline **never
mutates** its source list, which is why `AlertService` still owns all mutation
and this class can be static and stateless.

### File I/O: `java.io` and `StreamTokenizer`

`TextExporter` writes a human-readable log with `FileWriter`/`BufferedWriter`
and reads it back with `FileReader`/`BufferedReader` plus a
`StreamTokenizer`. It is deliberately separate from `DataStore`, which uses
`java.nio.file` for the application's own CSV storage — the exporter exists to
produce something a person can open in Notepad.

The `StreamTokenizer` is configured so that `' '` (32) to `'ÿ'` (255) are word
characters, which is what lets `location=Sector 14` survive a round trip;
`'|'` is an ordinary character acting as the field separator, and `'#'` starts
a comment so a log can be annotated by hand and still import.

### JDBC

`JdbcStore` talks to an embedded H2 database through `java.sql`:

| JDBC feature | Where |
|---|---|
| `DriverManager.getConnection(url, user, password)` | `connect()` |
| `PreparedStatement` with `?` binding | every insert and select |
| `executeUpdate()` | `CREATE TABLE`, `INSERT`, `DELETE` |
| `executeQuery()` + `ResultSet` cursor | `loadContacts()`, `loadAlerts()` |
| typed getters (`getInt`, `getString`, `getBoolean`, `getTimestamp`) | model mapping |
| `addBatch()` / `executeBatch()` | bulk insert of contacts and alerts |
| transaction with `commit()` / `rollback()` | `saveContacts()`, `saveAlerts()` |
| `COUNT(*)` aggregate | `rowCounts()` |
| try-with-resources | every statement and result set |

`?` binding is also the defence against SQL injection: the value is sent
separately from the statement text, so it can never be parsed as SQL. The test
suite proves this by storing a contact called
`Robert'); DROP TABLE contacts;--` and checking the table still exists.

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
docs/
  ProjectReport.docx         project report (Word): cover, chapters, appendices
  Presentation.pptx          project presentation (18 slides)
  dashboard.png              screenshot of the operator dashboard
  patient-view.png           screenshot of the patient view
  patient-status.png         screenshot of the status view after sending
  demo-output.txt            captured output of --demo
  advanced-output.txt        captured output of --advanced
  race-output.txt            captured output of --race
  test-output.txt            captured output of test.bat
  VIVA_PREP.md               ten questions and rehearsed answers for the viva
web/
  index.html                 the operator dashboard markup
  app.js                     polling, rendering and the four actions
  sos.html                   the patient page
  sos.js                     send, then follow that one alert
  styles.css                 the design system, hand written
src/sos/
  Main.java                  entry point, argument parsing, wiring, watcher startup
  Demo.java                  scripted walkthrough for --demo
  AdvancedDemo.java          JDBC, producer-consumer, streams and paging for --advanced
  RaceDemo.java              concurrency demonstration for --race
  SelfTest.java              231 assertions, no JUnit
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
    DeliveryQueue.java       bounded producer-consumer using wait/notifyAll
    OverdueWatcher.java      daemon Runnable polling for overdue alerts
  service/
    ContactService.java      registry, HashSet dedupe, TreeSet view, checked validation
    AlertService.java        PriorityQueue queue, HashMap index, TreeMap stats
    AlertAnalytics.java      read-only reporting built from Stream API pipelines
  storage/
    Store.java               the persistence seam both backends implement
    DataStore.java           CSV load/save, finally-guarded atomic writes
    JdbcBackedStore.java     adapts JdbcStore to Store, SQLException to IOException
    Csv.java                 quoting, escaping, multi-catch integer parsing
    TextExporter.java        FileWriter/FileReader + StreamTokenizer text log
    JdbcStore.java           JDBC persistence on embedded H2, PreparedStatement CRUD
  ui/
    Menu.java                the interactive menus
    Renderer.java            tables, alert cards, dashboard, delivery matrix
  util/
    Console.java             input with validation and EOF handling
    Table.java               aligned console tables
    Text.java                formatting, phone/email validation
    Style.java               optional ANSI colour
    Page.java                generic paging type
  web/
    Json.java                minimal JSON serialiser, no library
    WebServer.java           HttpServer, static files and the JSON API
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
2. `run.bat --advanced` to show JDBC, the producer-consumer queue, streams and paging.
3. `run.bat --race` to show the race condition and its fix.
4. Then `run.bat` live:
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
- **What is a generic type, and where do you use one you wrote yourself?**
  `Page<T>` in `util`. `T` is a type parameter, so one paging class serves
  contacts, alerts and notifications with no cast. Its factory is
  `static <T> Page<T> of(List<? extends T> source, ...)` — the
  `? extends T` is a bounded wildcard, which lets a `List<Contact>` be passed
  even though the parameter is not exactly `List<T>`.
- **What is the difference between `Iterator` and `ListIterator`?**
  `Iterator` moves forward only and cannot report a position. `ListIterator`
  moves both ways, can set/add during iteration, and reports
  `nextIndex()`/`previousIndex()`. `Page.of()` uses a `ListIterator` so paging
  does not assume `get(i)` is fast; `AdvancedDemo` walks notifications backwards
  with one to show the reverse direction.
- **Why a `while` loop around `wait()`, not an `if`?** A waiting thread can be
  woken without the condition becoming true — a spurious wakeup — and with
  `notifyAll()` several waiters wake and race for one free slot. The condition
  must therefore be re-tested after every wakeup.
- **Why `notifyAll()` instead of `notify()` in `DeliveryQueue`?** Producers and
  consumers wait on the same monitor. A single `notify()` may wake another
  producer when a consumer was needed, and neither can proceed, which deadlocks.
  `notifyAll()` wakes everyone and each waiter re-checks its own condition.
- **What does laziness mean for a stream?** Intermediate operations such as
  `filter` and `map` do nothing until a terminal operation runs.
  `filter(...).findFirst()` stops at the first match instead of scanning the
  whole list.
- **Does a stream modify the list it reads?** No. A pipeline never mutates its
  source, which is why `AlertAnalytics` is static, stateless and read-only while
  `AlertService` keeps sole ownership of mutation.
- **Why is `distinct()` not enough to deduplicate locations?** It compares with
  `equals`, so `"sector 14"` and `"Sector 14"` survive as different values. The
  code collects into a `TreeSet` carrying a case-insensitive `Comparator`, which
  deduplicates and orders in the same step.
- **Why `ArrayDeque` rather than `LinkedList` for the queue?** `ArrayDeque` is a
  resizable array with no per-element node allocation and constant-time
  operations at both ends, so it is faster and lighter for a FIFO.
- **What is the difference between `java.nio.file` and `java.io` here?**
  `DataStore` uses `java.nio.file` for the application's own storage: `Path`,
  `Files`, atomic move. `TextExporter` uses `java.io` character streams because
  its job is a human-readable export a person can open in Notepad, and it wants
  `StreamTokenizer` on the reading side.
- **Why `PreparedStatement` instead of building a SQL string?** It separates the
  statement text from the values, so a value can never be parsed as SQL — that
  is the defence against injection. It also lets the driver cache the plan, and
  it removes the quoting bugs that string concatenation invites.
- **Why is the database write wrapped in a transaction?** `saveAlerts` deletes
  then re-inserts. Without a transaction a failure part-way would leave the
  database empty. `commit()` publishes the whole change and `rollback()` undoes
  it, so the stored data is never half-written.
- **Why H2 and not MySQL?** MySQL needs a running server, credentials and a
  driver jar, and a demo that stops on a password prompt in front of an examiner
  is a disaster. Embedded H2 is a real relational database with real SQL and real
  JDBC, needs no server and no password, and the code is portable to MySQL by
  changing only the JDBC URL and driver class name.
- **How do you swap CSV for the database without touching the services?** The
  services hold a `Store` interface, not a concrete class. `DataStore` implements
  it with files, `JdbcBackedStore` with JDBC, and `Main` picks one before the
  services are constructed. Adding a third backend would mean writing one class
  and changing one line, with no change to the console, the dashboard or the
  domain rules.
- **Where does a save actually go in `--jdbc` mode?** To the database. The
  services write through the store they were built with, so a change made during
  a session is in `data/sosdb.mv.db` before the process exits, and the next
  `--jdbc` run reads it back. The CSV files are not written in this mode.
- **Why does a patient page exist if the dashboard already works?** Because the
  dashboard is an operator's screen. It shows a queue, a matrix and a history,
  which is exactly wrong for someone having an emergency. The patient page is one
  button and a default of Critical; both pages sit on the same API, so the split
  is presentation only and added no new rules.
- **How does the dashboard talk to the Java code?** `WebServer` exposes a small
  JSON API through the JDK's `com.sun.net.httpserver`. The browser polls
  `GET /api/state` and posts form-encoded commands; there is no framework and no
  separate back end.
- **The services are not thread-safe. Why does the server work?** Because
  `WebServer` serialises every service access on one monitor. The console
  assumed a single thread, so the server restores that assumption instead of
  rewriting the services for concurrency.
- **Why form-encoded requests rather than JSON bodies?** The JDK can decode
  `application/x-www-form-urlencoded` without help, so the project needs a JSON
  *writer* (30 lines) but no JSON *parser*. Fewer moving parts is the whole
  point of the no-dependency rule.
- **Is the dashboard reachable from another machine?** No. The server binds to
  `InetAddress.getLoopbackAddress()`, so it answers on `127.0.0.1` only. Static
  paths are also normalised and checked against `web/`, so `../` cannot escape
  the directory.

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
