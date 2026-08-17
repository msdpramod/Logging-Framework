package com.pramod.logging;

import com.pramod.logging.appender.Appender;
import com.pramod.logging.appender.AsyncAppender;
import com.pramod.logging.appender.InMemoryAppender;
import com.pramod.logging.exception.AppenderClosedException;
import com.pramod.logging.exception.InvalidLoggerNameException;
import com.pramod.logging.logger.Logger;
import com.pramod.logging.logger.LoggerFactory;
import com.pramod.logging.model.LogEvent;
import com.pramod.logging.model.LogLevel;
import com.pramod.logging.model.OverflowPolicy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class LoggingTest {

    // ---------- Effective level resolution ----------

    @Test
    void loggerWithExplicitLevelShouldUseItsOwnLevel() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example.service.UserService").setLevel(LogLevel.DEBUG);
        assertEquals(LogLevel.DEBUG, factory.getLogger("com.example.service.UserService").effectiveLevel());
    }

    @Test
    void loggerWithoutExplicitLevelShouldInheritFromNearestExplicitAncestor() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        assertEquals(LogLevel.WARN, factory.getLogger("com.example.service").effectiveLevel());
        assertEquals(LogLevel.WARN, factory.getLogger("com.example.web.Controller").effectiveLevel());
    }

    @Test
    void loggerShouldFallBackAllTheWayToRootWhenNothingElseIsSet() {
        LoggerFactory factory = new LoggerFactory();
        assertEquals(LogLevel.INFO, factory.getLogger("com.other.Thing").effectiveLevel());
    }

    @Test
    void aMoreSpecificExplicitLevelShouldWinOutrightOverALessSpecificOne() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        factory.getLogger("com.example.service.UserService").setLevel(LogLevel.DEBUG);

        assertEquals(LogLevel.DEBUG, factory.getLogger("com.example.service.UserService").effectiveLevel());
        assertEquals(LogLevel.WARN, factory.getLogger("com.example.service").effectiveLevel()); // unaffected by the deeper override
    }

    @Test
    void isEnabledForShouldRespectTheEffectiveLevel() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        Logger logger = factory.getLogger("com.example.service");

        assertFalse(logger.isEnabledFor(LogLevel.INFO));
        assertFalse(logger.isEnabledFor(LogLevel.DEBUG));
        assertTrue(logger.isEnabledFor(LogLevel.WARN));
        assertTrue(logger.isEnabledFor(LogLevel.ERROR));
    }

    @Test
    void belowThresholdMessagesShouldNotReachAppenders() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        InMemoryAppender appender = new InMemoryAppender();
        Logger logger = factory.getLogger("com.example.service");
        logger.addAppender(appender);

        logger.info("should be suppressed");
        logger.debug("should be suppressed");
        logger.warn("should appear");

        assertEquals(1, appender.events().size());
        assertEquals("should appear", appender.events().get(0).message());
    }

    // ---------- Appender additivity ----------

    @Test
    void appendersShouldAccumulateFromEveryAncestorByDefault() {
        LoggerFactory factory = new LoggerFactory();
        InMemoryAppender rootAppender = new InMemoryAppender();
        InMemoryAppender midAppender = new InMemoryAppender();
        factory.root().addAppender(rootAppender);
        factory.getLogger("com.example").addAppender(midAppender);

        factory.getLogger("com.example.service.UserService").info("hello");

        assertEquals(1, rootAppender.events().size());
        assertEquals(1, midAppender.events().size());
    }

    @Test
    void additivityFalseShouldStopPropagationAtThatLogger() {
        LoggerFactory factory = new LoggerFactory();
        InMemoryAppender rootAppender = new InMemoryAppender();
        InMemoryAppender midAppender = new InMemoryAppender();
        factory.root().addAppender(rootAppender);
        factory.getLogger("com.example").addAppender(midAppender);
        factory.getLogger("com.example.service").setAdditive(false); // no own appenders

        factory.getLogger("com.example.service.UserService").info("hello");

        assertTrue(rootAppender.events().isEmpty(), "propagation should have stopped before reaching root");
        assertTrue(midAppender.events().isEmpty(), "propagation should have stopped before reaching com.example");
    }

    @Test
    void additivityFalseShouldStillIncludeThatLoggersOwnAppenders() {
        LoggerFactory factory = new LoggerFactory();
        InMemoryAppender rootAppender = new InMemoryAppender();
        InMemoryAppender ownAppender = new InMemoryAppender();
        factory.root().addAppender(rootAppender);
        Logger cutoff = factory.getLogger("com.example.service");
        cutoff.addAppender(ownAppender);
        cutoff.setAdditive(false);

        factory.getLogger("com.example.service.UserService").info("hello");

        assertEquals(1, ownAppender.events().size());
        assertTrue(rootAppender.events().isEmpty());
    }

    // ---------- LoggerFactory ----------

    @Test
    void sameLoggerNameShouldReturnTheSameInstance() {
        LoggerFactory factory = new LoggerFactory();
        assertSame(factory.getLogger("com.example"), factory.getLogger("com.example"));
    }

    @Test
    void shouldRejectBlankLoggerName() {
        LoggerFactory factory = new LoggerFactory();
        assertThrows(InvalidLoggerNameException.class, () -> factory.getLogger(""));
        assertThrows(InvalidLoggerNameException.class, () -> factory.getLogger(null));
    }

    // ---------- Async appender ----------

    @Test
    void dropPolicyShouldDiscardEventsWhenTheQueueIsFullWithoutBlockingTheCaller() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Appender blockingDelegate = event -> {
            started.countDown();
            awaitUninterruptibly(release);
        };
        AsyncAppender async = new AsyncAppender(blockingDelegate, 5, OverflowPolicy.DROP);
        try {
            async.append(sampleEvent("first"));
            started.await();

            for (int i = 0; i < 5; i++) {
                async.append(sampleEvent("fill" + i));
            }
            async.append(sampleEvent("overflow1"));
            async.append(sampleEvent("overflow2"));

            assertEquals(2, async.droppedCount());
        } finally {
            release.countDown();
            async.close();
        }
    }

    @Test
    void blockPolicyShouldBlockTheCallerUntilSpaceIsAvailable() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Appender blockingDelegate = event -> {
            started.countDown();
            awaitUninterruptibly(release);
        };
        AsyncAppender async = new AsyncAppender(blockingDelegate, 2, OverflowPolicy.BLOCK);
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            async.append(sampleEvent("first")); // picked up immediately, worker now blocks
            started.await();
            async.append(sampleEvent("fill1")); // fills the queue (capacity 2)
            async.append(sampleEvent("fill2"));

            Future<?> blockedAppend = executor.submit(() -> async.append(sampleEvent("should-block")));

            assertThrows(java.util.concurrent.TimeoutException.class, () -> blockedAppend.get(300, TimeUnit.MILLISECONDS));

            release.countDown(); // worker drains one item, freeing a slot
            blockedAppend.get(2, TimeUnit.SECONDS); // should now complete
        } finally {
            release.countDown();
            executor.shutdownNow();
            async.close();
        }
    }

    @Test
    void closeShouldDrainRemainingQueuedEventsBeforeReturning() throws Exception {
        InMemoryAppender delegate = new InMemoryAppender();
        AsyncAppender async = new AsyncAppender(delegate, 10, OverflowPolicy.DROP);

        for (int i = 0; i < 5; i++) {
            async.append(sampleEvent("msg" + i));
        }
        async.close();

        assertEquals(5, delegate.events().size());
    }

    @Test
    void shouldRejectAppendingAfterClose() {
        InMemoryAppender delegate = new InMemoryAppender();
        AsyncAppender async = new AsyncAppender(delegate, 10, OverflowPolicy.DROP);
        async.close();
        assertThrows(AppenderClosedException.class, () -> async.append(sampleEvent("too late")));
    }

    private void awaitUninterruptibly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private LogEvent sampleEvent(String message) {
        return new LogEvent("test", LogLevel.INFO, message, java.time.Instant.now(), Thread.currentThread().getName());
    }

    // ---------- Concurrency: hierarchy access under load ----------

    @Test
    void concurrentLoggerCreationAndLoggingShouldNotCorruptTheHierarchy() throws Exception {
        LoggerFactory factory = new LoggerFactory();
        InMemoryAppender appender = new InMemoryAppender();
        factory.root().addAppender(appender);

        int threadCount = 10;
        int callsPerThread = 50;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startSignal = new CountDownLatch(1);

        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int t = 0; t < threadCount; t++) {
                final int threadId = t;
                futures.add(executor.submit(() -> {
                    startSignal.await();
                    for (int i = 0; i < callsPerThread; i++) {
                        Logger logger = factory.getLogger("com.example.worker" + threadId);
                        logger.info("message " + i);
                    }
                    return null;
                }));
            }
            startSignal.countDown();
            for (Future<?> f : futures) {
                f.get();
            }

            assertEquals(threadCount * callsPerThread, appender.events().size());
        } finally {
            executor.shutdownNow();
        }
    }
}
