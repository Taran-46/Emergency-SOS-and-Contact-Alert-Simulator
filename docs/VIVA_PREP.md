# Viva preparation

Notes for defending the project in person. Read the ten questions the night
before, then rehearse the commands in the last section, because the strongest
answer is a demonstration rather than a description.

---

## The 45-second answer

> It is an emergency dispatch simulator. A contact registry stores who should be
> called; an SOS alert carries a severity, a location and a life cycle; a triage
> queue always puts the most urgent unacknowledged alert at the head; a
> notification engine fans each alert out across call, SMS and email with a
> simulated failure rate, and records every attempt; and the whole thing is
> viewable from a console menu or a browser dashboard. Every part of it is a
> deliberate data-structure or language-feature choice, not framework
> plumbing — the collections, generics, streams, exceptions, threads, file I/O
> and JDBC are all doing real work.

---

## Numbers worth memorising

| Thing | Value |
|---|---|
| Assertions passing | **231**, across **23** areas |
| Java source files / physical lines | **42** / **7,556** |
| Front-end files | **3** (`index.html`, `styles.css`, `app.js`) |
| Compiler warnings under `-Xlint:all` | **0** |
| External dependencies | none required; **one optional** (H2 for `--jdbc`) |
| Triage queue | `PriorityQueue`, **O(log n)** insert and extract |
| Delivery matrix | `int[4][3]` — 4 severities by 3 channels |
| Producer-consumer queue | bounded at **capacity 4**, `wait`/`notifyAll` |
| Race demonstration | 10 threads x 2,000 = 20,000 increments, **loss varies per run** |
| Dashboard | loopback only, polls `/api/state` every **2.5 s** |

The race number is the one figure that legitimately changes every run — say so
before an examiner catches it. That variability *is* the proof it is a genuine
race rather than a scripted failure.

---

## Ten questions you will be asked

**1. Walk me through the project.**

Registry to alert to dispatch to record. `ContactService` owns contacts and a
`HashSet` of canonical phone digits so duplicate detection is O(1).
`AlertService.raise()` takes a severity, a location and a description, creates a
`SosAlert`, and puts it on a `PriorityQueue`. `NotificationEngine` decides which
channels that severity entitles the contacts to, runs one worker thread per
contact, and writes the results into a `DeliveryLog`. `DataStore` persists to
CSV; `JdbcStore` does the same over JDBC when `--jdbc` is passed. `Menu` renders
it on the console; `WebServer` renders it in a browser. Both front ends call the
same services.

**2. Why is the triage queue a `PriorityQueue` and not a sorted list?**

Insert and extract are both O(log n) in a binary heap. A sorted list costs
O(n log n) to re-sort, and in a sorted list every insert is a shift. The queue
is read far more often than it is mutated, so the heap's cheap extract is the
right shape. The comparator has three levels: `OPEN` before acknowledged, then
higher severity, then older first — so a `LOW` alert raised after a `CRITICAL`
one still sits below it.

**3. `PriorityQueue` iterates in arbitrary order. Does that break your display?**

It would if I iterated it directly, so the renderer drains a copy and sorts
explicitly. Only the head of a heap is guaranteed to be the minimum; the rest is
unspecified order. That is a documented property, not a bug.

**4. You change severity after an alert is already in the queue. Is that safe?**

No — mutating a field the comparator reads breaks the heap invariant. So
`rebuildQueue()` runs after every escalation. It is O(n), and that is the honest
cost of a mutable priority. I could have made severity immutable and re-inserted,
but then the alert's identity changes and the history is harder to follow.

**5. Where do generics and the Stream API actually earn their place?**

Generics: `Page<T>` is a hand-written paging type with an iterator and a bounded
page count, used for contacts and for alerts. Streams: `AlertAnalytics` builds
the reporting layer as pipelines — `groupingBy` with `counting` for the severity
breakdown, `flatMap` over each alert's notifications then `averagingDouble` for
the delivery rate, `DoubleSummaryStatistics` for response times, `max` with a
comparator for the busiest location, `joining` for the one-line summary, and
`distinct` for the location list. No loop-and-accumulate anywhere in reporting.
`SelfTest` also asserts the laziness: a `filter` followed by `findFirst` does not
walk the rest of the source.

**6. Why are some exceptions checked and others unchecked?**

Retryable user input is checked, because the caller can fix it —
`InvalidContactException` for a malformed phone, `NoActiveContactsException` when
nobody is active to notify. An internal state error the caller cannot repair is
unchecked — `AlertNotFoundException` for an id that does not exist. The rule is
"can the immediate caller do anything about it?", not "how bad is it?".

**7. Show me the race condition.**

`--race`. Ten threads do 20,000 read-modify-write increments of a shared counter
with no lock; the count comes up short by a different amount each run because
`i = i + 1` is three bytecodes and the interleaving is unpredictable. Then the
same run with `synchronized (this)` counts exactly 20,000. The three conditions
are shared mutable state, concurrent access, and a non-atomic operation — remove
any one and the race disappears.

**8. Why `notifyAll()` and not `notify()`?**

In `DeliveryQueue`, producers and consumers wait on the same monitor. A single
`notify()` can wake a thread on the wrong side of the queue, which then finds the
condition still false and goes back to sleep — leaving the thread that could have
made progress blocked. `notifyAll()` is safe and, at this scale, free. The loop
around `wait()` is mandatory anyway, because a wakeup can be spurious: you
re-test the condition, you never assume the wakeup means your condition is true.

**9. Why write JSON by hand instead of using a library?**

The brief allows no external libraries, and I only need *serialisation*. Requests
arrive form-encoded, which the JDK's `URLDecoder` already understands, so the
asymmetry is deliberate: a writer is about thirty lines, a parser is where bugs
live, and the project has no reason to own one.

**10. Why H2 rather than MySQL?**

Embedded H2 needs no server, no port and no password, so a demonstration cannot
fail on credentials. It is still a real relational database with real SQL, real
prepared statements and real transactions — the JDBC code is unchanged and moves
to MySQL by changing the URL and the driver class name.

---

## Commands to have ready

```bat
test.bat                 :: 231 assertions and a per-area summary table
run.bat --demo           :: the ten-step walkthrough, no input needed
run.bat --advanced       :: JDBC round trip, producer-consumer, streams, paging
run.bat --race           :: the race, measured, then the fix
run.bat --web            :: operator dashboard and patient view on http://127.0.0.1:8080
run.bat --jdbc           :: the application on the database backend
```

Know what each one proves. `--demo` proves the domain works end to end.
`--advanced` proves the syllabus features compile and run against a real
database. `--race` proves the concurrency claim rather than asserting it.
`--web` proves the front end is a view over the same services.

---

## Traps, and the honest answer to each

- **"Is this AI-generated?"** Every line is explainable, and the fastest proof is
  to open the file they name and walk the method. If you do not know a line, say
  what it does at the level you *do* know, and say you would have to check the
  detail — guessing is worse than an honest boundary.
- **"Why is the race number different from the report?"** Because it is a real
  race. The report quotes the committed capture and says the loss varies.
- **"Your dashboard has no login."** Correct, and it is not exposed: the server
  binds to `InetAddress.getLoopbackAddress()`, so it answers on `127.0.0.1`
  only, and static paths are normalised and checked against `web/`.
- **"Deliveries do not actually send anything."** Correct. Nothing is dialled or
  sent; the value is in the attempt model, the channel policy per severity, and
  the recorded outcome. Swapping a `Notifier` implementation for a real gateway
  is an exercise in the abstraction, not a rewrite.
- **"Two copies of the app editing the storage?"** Not guarded, and the CSV
  writer takes no file lock. It is a single-user tool and the report says so.
- **"Why a patient page when the dashboard already works?"** Because the
  dashboard is an operator's screen: queue, matrix, history. Someone having an
  emergency should not be reading a triage board. The patient page is one action
  with Critical as the default, and it calls the same API, so nothing about the
  rules changed — only how they are presented.

---

## If they ask you to change something live

The changes that are safe and show real understanding:

- Add a `Severity` level: the constructor takes a label, a level and a response
  window, so one enum constant plus a channel-policy entry is the whole change.
- Add a channel: implement `Notifier` and register it in the engine's map. No
  `switch` anywhere needs touching — that is why routing is polymorphic.
- Add an assertion to `SelfTest`: it is plain Java with a `check(name, boolean)`
  helper, and the summary table updates itself.
- Change the overdue window: it lives on the severity, not scattered in the
  renderer.

Avoid live-editing the comparator or the queue while a build is running — the
result is exactly the heap-invariant problem from question 4.
