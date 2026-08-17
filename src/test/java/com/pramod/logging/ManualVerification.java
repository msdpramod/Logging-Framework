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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class ManualVerification {

    static int passed = 0;
    static int failed = 0;

    public static void main(String[] args) throws Exception {
        loggerWithExplicitLevelShouldUseItsOwnLevel();
        loggerWithoutExplicitLevelShouldInheritFromNearestExplicitAncestor();
        loggerShouldFallBackAllTheWayToRootWhenNothingElseIsSet();
        aMoreSpecificExplicitLevelShouldWinOutrightOverALessSpecificOne();
        isEnabledForShouldRespectTheEffectiveLevel();
        belowThresholdMessagesShouldNotReachAppenders();
        appendersShouldAccumulateFromEveryAncestorByDefault();
        additivityFalseShouldStopPropagationAtThatLogger();
        additivityFalseShouldStillIncludeThatLoggersOwnAppenders();
        sameLoggerNameShouldReturnTheSameInstance();
        shouldRejectBlankLoggerName();
        dropPolicyShouldDiscardEventsWhenTheQueueIsFullWithoutBlockingTheCaller();
        blockPolicyShouldBlockTheCallerUntilSpaceIsAvailable();
        closeShouldDrainRemainingQueuedEventsBeforeReturning();
        shouldRejectAppendingAfterClose();
        concurrentLoggerCreationAndLoggingShouldNotCorruptTheHierarchy();

        System.out.println("\n" + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("PASS  " + name); }
        else { failed++; System.out.println("FAIL  " + name); }
    }

    static void loggerWithExplicitLevelShouldUseItsOwnLevel() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example.service.UserService").setLevel(LogLevel.DEBUG);
        check("loggerWithExplicitLevelShouldUseItsOwnLevel",
                factory.getLogger("com.example.service.UserService").effectiveLevel() == LogLevel.DEBUG);
    }

    static void loggerWithoutExplicitLevelShouldInheritFromNearestExplicitAncestor() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        check("loggerWithoutExplicitLevelShouldInheritFromNearestExplicitAncestor",
                factory.getLogger("com.example.service").effectiveLevel() == LogLevel.WARN
                        && factory.getLogger("com.example.web.Controller").effectiveLevel() == LogLevel.WARN);
    }

    static void loggerShouldFallBackAllTheWayToRootWhenNothingElseIsSet() {
        LoggerFactory factory = new LoggerFactory();
        check("loggerShouldFallBackAllTheWayToRootWhenNothingElseIsSet",
                factory.getLogger("com.other.Thing").effectiveLevel() == LogLevel.INFO);
    }

    static void aMoreSpecificExplicitLevelShouldWinOutrightOverALessSpecificOne() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        factory.getLogger("com.example.service.UserService").setLevel(LogLevel.DEBUG);
        check("aMoreSpecificExplicitLevelShouldWinOutrightOverALessSpecificOne",
                factory.getLogger("com.example.service.UserService").effectiveLevel() == LogLevel.DEBUG
                        && factory.getLogger("com.example.service").effectiveLevel() == LogLevel.WARN);
    }

    static void isEnabledForShouldRespectTheEffectiveLevel() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        Logger logger = factory.getLogger("com.example.service");
        check("isEnabledForShouldRespectTheEffectiveLevel",
                !logger.isEnabledFor(LogLevel.INFO) && !logger.isEnabledFor(LogLevel.DEBUG)
                        && logger.isEnabledFor(LogLevel.WARN) && logger.isEnabledFor(LogLevel.ERROR));
    }

    static void belowThresholdMessagesShouldNotReachAppenders() {
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        InMemoryAppender appender = new InMemoryAppender();
        Logger logger = factory.getLogger("com.example.service");
        logger.addAppender(appender);

        logger.info("should be suppressed");
        logger.debug("should be suppressed");
        logger.warn("should appear");

        check("belowThresholdMessagesShouldNotReachAppenders",
                appender.events().size() == 1 && appender.events().get(0).message().equals("should appear"));
    }

    static void appendersShouldAccumulateFromEveryAncestorByDefault() {
        LoggerFactory factory = new LoggerFactory();
        InMemoryAppender rootAppender = new InMemoryAppender();
        InMemoryAppender midAppender = new InMemoryAppender();
        factory.root().addAppender(rootAppender);
        factory.getLogger("com.example").addAppender(midAppender);

        factory.getLogger("com.example.service.UserService").info("hello");

        check("appendersShouldAccumulateFromEveryAncestorByDefault",
                rootAppender.events().size() == 1 && midAppender.events().size() == 1);
    }

    static void additivityFalseShouldStopPropagationAtThatLogger() {
        LoggerFactory factory = new LoggerFactory();
        InMemoryAppender rootAppender = new InMemoryAppender();
        InMemoryAppender midAppender = new InMemoryAppender();
        factory.root().addAppender(rootAppender);
        factory.getLogger("com.example").addAppender(midAppender);
        factory.getLogger("com.example.service").setAdditive(false);

        factory.getLogger("com.example.service.UserService").info("hello");

        check("additivityFalseShouldStopPropagationAtThatLogger",
                rootAppender.events().isEmpty() && midAppender.events().isEmpty());
    }

    static void additivityFalseShouldStillIncludeThatLoggersOwnAppenders() {
        LoggerFactory factory = new LoggerFactory();
        InMemoryAppender rootAppender = new InMemoryAppender();
        InMemoryAppender ownAppender = new InMemoryAppender();
        factory.root().addAppender(rootAppender);
        Logger cutoff = factory.getLogger("com.example.service");
        cutoff.addAppender(ownAppender);
        cutoff.setAdditive(false);

        factory.getLogger("com.example.service.UserService").info("hello");

        check("additivityFalseShouldStillIncludeThatLoggersOwnAppenders",
                ownAppender.events().size() == 1 && rootAppender.events().isEmpty());
    }

    static void sameLoggerNameShouldReturnTheSameInstance() {
        LoggerFactory factory = new LoggerFactory();
        check("sameLoggerNameShouldReturnTheSameInstance",
                factory.getLogger("com.example") == factory.getLogger("com.example"));
    }

    static void shouldRejectBlankLoggerName() {
        LoggerFactory factory = new LoggerFactory();
        boolean t1 = false, t2 = false;
        try { factory.getLogger(""); } catch (InvalidLoggerNameException e) { t1 = true; }
        try { factory.getLogger(null); } catch (InvalidLoggerNameException e) { t2 = true; }
        check("shouldRejectBlankLoggerName", t1 && t2);
    }

    static void awaitUninterruptibly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static LogEvent sampleEvent(String message) {
        return new LogEvent("test", LogLevel.INFO, message, java.time.Instant.now(), Thread.currentThread().getName());
    }

    static void dropPolicyShouldDiscardEventsWhenTheQueueIsFullWithoutBlockingTheCaller() throws Exception {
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
            check("dropPolicyShouldDiscardEventsWhenTheQueueIsFullWithoutBlockingTheCaller", async.droppedCount() == 2);
        } finally {
            release.countDown();
            async.close();
        }
    }

    static void blockPolicyShouldBlockTheCallerUntilSpaceIsAvailable() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Appender blockingDelegate = event -> {
            started.countDown();
            awaitUninterruptibly(release);
        };
        AsyncAppender async = new AsyncAppender(blockingDelegate, 2, OverflowPolicy.BLOCK);
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            async.append(sampleEvent("first"));
            started.await();
            async.append(sampleEvent("fill1"));
            async.append(sampleEvent("fill2"));

            Future<?> blockedAppend = executor.submit(() -> async.append(sampleEvent("should-block")));

            boolean stayedBlocked = false;
            try {
                blockedAppend.get(300, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                stayedBlocked = true;
            }

            release.countDown();
            blockedAppend.get(2, TimeUnit.SECONDS); // should now complete without throwing

            check("blockPolicyShouldBlockTheCallerUntilSpaceIsAvailable", stayedBlocked);
        } finally {
            release.countDown();
            executor.shutdownNow();
            async.close();
        }
    }

    static void closeShouldDrainRemainingQueuedEventsBeforeReturning() {
        InMemoryAppender delegate = new InMemoryAppender();
        AsyncAppender async = new AsyncAppender(delegate, 10, OverflowPolicy.DROP);
        for (int i = 0; i < 5; i++) {
            async.append(sampleEvent("msg" + i));
        }
        async.close();
        check("closeShouldDrainRemainingQueuedEventsBeforeReturning", delegate.events().size() == 5);
    }

    static void shouldRejectAppendingAfterClose() {
        InMemoryAppender delegate = new InMemoryAppender();
        AsyncAppender async = new AsyncAppender(delegate, 10, OverflowPolicy.DROP);
        async.close();
        boolean threw = false;
        try { async.append(sampleEvent("too late")); } catch (AppenderClosedException e) { threw = true; }
        check("shouldRejectAppendingAfterClose", threw);
    }

    static void concurrentLoggerCreationAndLoggingShouldNotCorruptTheHierarchy() throws Exception {
        LoggerFactory factory = new LoggerFactory();
        InMemoryAppender appender = new InMemoryAppender();
        factory.root().addAppender(appender);

        int threadCount = 10;
        int callsPerThread = 50;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startSignal = new CountDownLatch(1);

        try {
            List<Future<?>> futures = new ArrayList<>();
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
            check("concurrentLoggerCreationAndLoggingShouldNotCorruptTheHierarchy",
                    appender.events().size() == threadCount * callsPerThread);
        } finally {
            executor.shutdownNow();
        }
    }
}
