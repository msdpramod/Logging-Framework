package com.pramod.logging;

import com.pramod.logging.appender.Appender;
import com.pramod.logging.appender.AsyncAppender;
import com.pramod.logging.appender.InMemoryAppender;
import com.pramod.logging.logger.Logger;
import com.pramod.logging.logger.LoggerFactory;
import com.pramod.logging.model.LogEvent;
import com.pramod.logging.model.LogLevel;
import com.pramod.logging.model.OverflowPolicy;

import java.util.concurrent.CountDownLatch;

/**
 * Run with: java -cp out com.pramod.logging.LoggingApplication
 */
public final class LoggingApplication {

    public static void main(String[] args) throws Exception {
        System.out.println("--- Effective level resolution: stops at the first explicit ancestor ---");
        LoggerFactory factory = new LoggerFactory();
        factory.getLogger("com.example").setLevel(LogLevel.WARN);
        factory.getLogger("com.example.service.UserService").setLevel(LogLevel.DEBUG);

        System.out.println("com.example.service.UserService (explicit DEBUG): "
                + factory.getLogger("com.example.service.UserService").effectiveLevel());
        System.out.println("com.example.service (inherits from com.example): "
                + factory.getLogger("com.example.service").effectiveLevel());
        System.out.println("com.example.web.Controller (inherits from com.example): "
                + factory.getLogger("com.example.web.Controller").effectiveLevel());
        System.out.println("com.other.Thing (inherits all the way to ROOT): "
                + factory.getLogger("com.other.Thing").effectiveLevel());

        System.out.println("\n--- Appender additivity: accumulates up the chain, unless cut off ---");
        LoggerFactory f2 = new LoggerFactory();
        InMemoryAppender consoleLike = new InMemoryAppender();
        InMemoryAppender fileLike = new InMemoryAppender();
        f2.root().addAppender(consoleLike);
        f2.getLogger("com.example").addAppender(fileLike);

        Logger userService = f2.getLogger("com.example.service.UserService");
        userService.info("normal message");
        System.out.println("Normal (additive) logger reaches both appenders: console="
                + consoleLike.events().size() + ", file=" + fileLike.events().size());

        LoggerFactory f3 = new LoggerFactory();
        InMemoryAppender consoleLike2 = new InMemoryAppender();
        InMemoryAppender fileLike2 = new InMemoryAppender();
        f3.root().addAppender(consoleLike2);
        f3.getLogger("com.example").addAppender(fileLike2);
        f3.getLogger("com.example.service").setAdditive(false); // no own appenders either
        f3.getLogger("com.example.service.UserService").warn("cut off before reaching anything");
        System.out.println("additive=false with no own appenders reaches NEITHER: console="
                + consoleLike2.events().size() + ", file=" + fileLike2.events().size());

        System.out.println("\n--- Async appender: DROP policy under a saturated queue ---");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Appender blockingDelegate = event -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        AsyncAppender async = new AsyncAppender(blockingDelegate, 5, OverflowPolicy.DROP);
        Logger asyncLogger = f2.getLogger("async-demo");
        asyncLogger.addAppender(async);
        asyncLogger.setLevel(LogLevel.INFO);

        asyncLogger.info("first"); // picked up by worker, which then blocks
        started.await();
        for (int i = 0; i < 5; i++) {
            asyncLogger.info("fill" + i); // fills the queue to capacity
        }
        asyncLogger.info("overflow"); // should be dropped
        System.out.println("Dropped count after overflowing a full queue: " + async.droppedCount());

        release.countDown();
        async.close();
    }
}
