# Logging Framework — LLD Implementation

A complete, thread-safe logging framework with real Log4j/Logback-style
hierarchical logger configuration — effective-level resolution and
appender additivity, two related but deliberately different
hierarchy-walking behaviors — plus an async appender whose overflow
policy is a genuine design decision, not an afterthought.

## Problem Statement

Design and implement a **logging framework**: named, hierarchically
organized loggers with configurable severity thresholds, one or more
output destinations (appenders) per logger, and an asynchronous
appender that decouples I/O cost from the calling thread.

### Functional Requirements

1. **Hierarchical loggers**
   - Loggers are named with dot-separated hierarchy, e.g.
     `com.example.service.UserService`, mirroring Java package names.
   - Requesting a logger by name auto-creates it (and any missing
     ancestors) if it doesn't already exist yet.
   - A logger's *effective* level is its own explicitly configured
     level if it has one, otherwise the nearest ancestor's explicit
     level, walking up to a ROOT logger that always has one.

2. **Appenders**
   - A log event that clears the effective level threshold is
     delivered to every appender attached anywhere from the logger
     itself up through its ancestor chain — not just the nearest one.
   - A logger can disable this upward propagation ("additivity") so
     only its own directly-attached appenders (if any) receive events
     from it, cutting off everything above it in the hierarchy.

3. **Asynchronous appending**
   - Wrapping any appender in an async appender must decouple the
     cost of the underlying I/O from the calling thread via a bounded
     queue and a background worker.
   - What happens when that queue is full must be a configurable
     policy: block the caller until space frees up, or drop the event
     and count it.
   - Closing an async appender must drain whatever is still queued
     before returning, not abandon it.

### Non-Functional Requirements

- **The logging hot path must stay cheap**: actual log calls (the
  overwhelmingly common operation) should not pay for a lock that
  configuration changes (the rare operation) don't actually need.
- **Thread safety** for concurrent logger creation, configuration, and
  logging from many threads at once, and for the async appender's
  queue under real producer/consumer contention.

### Out of Scope (for this implementation)

- Persisting configuration (property files, XML/YAML config) — this
  project models the configuration API itself, not a particular
  serialized format for it.
- Log rotation, compression, or actual file I/O — appenders in this
  project write to a `PrintStream` or capture events in memory; a real
  `FileAppender` would need rotation policy decisions that are a
  genuinely separate concern from the hierarchy and async mechanics
  this project focuses on.
- Structured/JSON logging or MDC (mapped diagnostic context) —
  real, common features, but additions to the formatting layer rather
  than core to the hierarchy resolution this project centers on.

## Structure

```
src/main/java/com/pramod/logging/
├── LoggingApplication.java           # runnable demo (has a main method)
│
├── exception/                        # custom runtime exceptions
│   ├── InvalidLoggerNameException.java
│   └── AppenderClosedException.java
│
├── model/
│   ├── LogLevel.java, LogEvent.java, OverflowPolicy.java
│
├── format/
│   ├── LogFormatter.java, SimpleFormatter.java
│
├── appender/
│   ├── Appender.java
│   ├── ConsoleAppender.java, InMemoryAppender.java
│   └── AsyncAppender.java             # bounded queue + configurable overflow
│
└── logger/
    ├── Logger.java                    # effective level + additivity
    └── LoggerFactory.java             # the aggregate root

src/test/java/com/pramod/logging/
├── LoggingTest.java                   # JUnit 5 suite
└── ManualVerification.java            # plain-assertion runner (no JUnit needed)
```

## Flow of Implementation

```
├── LogLevel.java, LogEvent.java, OverflowPolicy.java
├── LogFormatter.java, SimpleFormatter.java
├── Appender.java, ConsoleAppender.java, InMemoryAppender.java, AsyncAppender.java
├── Logger.java, LoggerFactory.java
├── InvalidLoggerNameException.java, AppenderClosedException.java
└── LoggingApplication.java        # runnable demo (has a main method)
```

## Design notes (things an interviewer will probe)

- **Effective-level resolution and appender collection are two
  different hierarchy-walking algorithms, not the same walk reused
  twice, and conflating them is a real, common mistake worth calling
  out explicitly.** `effectiveLevel()` STOPS at the first ancestor
  (starting from itself) with an explicit level set - a more specific
  configuration wins outright, full stop. `collectAppenders()`
  ACCUMULATES from every level it visits, continuing all the way to
  the root unless it crosses a logger with `additive=false`, at which
  point it includes that logger's own appenders and then stops -
  ancestors above it are never reached. Both behaviors were hand-
  traced through concrete scenarios before writing any code, including
  the genuinely surprising case where a non-additive logger with no
  appenders of its own produces silent, total output loss for
  everything below it - a real Log4j/Logback configuration gotcha,
  reproduced deliberately rather than "fixed."
- **`Logger`'s hot-path fields are lock-free by design, a genuine
  departure from this series' usual "synchronize the whole thing"
  default, made for a specific, stated reason.** `explicitLevel` and
  `additive` are `volatile`; the appender list is a
  `CopyOnWriteArrayList`. A logging framework's core promise is that
  logging calls themselves stay cheap - they happen far more often
  than configuration changes (setting a level, attaching an appender),
  so paying lock overhead on every single log call to protect against
  rare configuration writes would be exactly backwards for this
  domain. `LoggerFactory.getLogger()` is `synchronized`, deliberately,
  since building the ancestor chain during auto-creation is where
  actual coordination is needed - the trade-off is applied selectively,
  not uniformly.
- **A real hazard was caught and fixed during design, before any test
  ran against it: `LoggerFactory` builds missing ancestors via a plain
  get-then-put loop, not `Map.computeIfAbsent`.** Auto-creating
  `com.example.service.UserService` needs to recursively ensure
  `com.example.service` and `com.example` exist too - and recursively
  mutating the same map from inside a `computeIfAbsent` mapping
  function is explicitly undefined behavior for `ConcurrentHashMap`
  and a genuine correctness risk even behind an external lock. This is
  exactly the kind of subtle bug that's easy to introduce by reaching
  for the "obviously idiomatic" JDK method without checking whether its
  contract actually permits the recursive use case.
- **`AsyncAppender`'s overflow policy is a genuinely different
  concurrency shape than the sibling Pub-Sub project's retry model,**
  worth being explicit about rather than treating as "more of the same
  queue stuff." Pub-Sub's problem was an event ALREADY ACCEPTED
  failing during processing, handled with retry-then-dead-letter. This
  is about whether an event gets accepted into the queue in the first
  place under load - a producer-side backpressure decision
  (`BLOCK` vs. `DROP`), not a consumer-side failure-recovery one.
  `blockPolicyShouldBlockTheCallerUntilSpaceIsAvailable` proves the
  blocking behavior deterministically (not via a hopeful sleep): a
  synchronization-latch-based blocking delegate holds the worker
  thread, the test confirms a `TimeoutException` on a 300ms wait for
  the blocked caller, then releases the worker and confirms the caller
  completes promptly afterward.
- **`close()` drains rather than abandons pending events - a
  deliberate correctness choice caught while designing the shutdown
  path, not the first draft.** An interrupt-based shutdown would risk
  the worker thread exiting mid-drain, silently losing whatever was
  still queued. Instead, `close()` sets a flag and lets the worker's
  own loop condition (`!closed || !queue.isEmpty()`) naturally finish
  draining before exiting, then joins the thread -
  `closeShouldDrainRemainingQueuedEventsBeforeReturning` confirms all
  5 queued events reach the delegate even though none of them had been
  processed yet at the moment `close()` was called.

## Run the demo (no external dependencies)

```bash
javac -d out $(find src/main/java -name "*.java")
java -cp out com.pramod.logging.LoggingApplication
```

## Run the tests (requires Maven + internet access to Maven Central)

```bash
mvn test
```

## Run the demo via Maven

```bash
mvn compile exec:java
```
