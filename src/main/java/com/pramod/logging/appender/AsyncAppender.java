package com.pramod.logging.appender;

import com.pramod.logging.exception.AppenderClosedException;
import com.pramod.logging.model.LogEvent;
import com.pramod.logging.model.OverflowPolicy;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Decouples the cost of actual I/O from the calling (logging) thread
 * via a bounded queue drained by a background worker. What happens
 * when the queue fills up is a genuine design decision, not an
 * afterthought - {@link OverflowPolicy#BLOCK} makes the calling
 * thread wait for space (never loses a message, but a burst of
 * logging can now slow down application threads); {@link OverflowPolicy#DROP}
 * never blocks the caller but silently discards the event, tracked
 * via {@link #droppedCount()}.
 *
 * <p>This is a genuinely different concurrency shape than the sibling
 * Pub-Sub project's retry-then-dead-letter model: Pub-Sub's problem
 * was an event that was already ACCEPTED failing during processing;
 * this is about whether an event gets ACCEPTED into the queue in the
 * first place under load - a producer-side backpressure decision, not
 * a consumer-side failure-recovery one.
 *
 * <p>{@link #close()} sets a flag and lets the worker drain whatever
 * is still queued before exiting, rather than interrupting it
 * immediately - an interrupt-based shutdown would risk abandoning
 * pending messages mid-drain, defeating the point of a "graceful"
 * close.
 */
public final class AsyncAppender implements Appender, AutoCloseable {

    private final Appender delegate;
    private final BlockingQueue<LogEvent> queue;
    private final OverflowPolicy overflowPolicy;
    private final AtomicLong droppedCount = new AtomicLong();
    private final Thread workerThread;
    private volatile boolean closed = false;

    public AsyncAppender(Appender delegate, int capacity, OverflowPolicy overflowPolicy) {
        this.delegate = delegate;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.overflowPolicy = overflowPolicy;
        this.workerThread = new Thread(this::drainLoop, "async-appender-worker");
        this.workerThread.setDaemon(true);
        this.workerThread.start();
    }

    @Override
    public void append(LogEvent event) {
        if (closed) {
            throw new AppenderClosedException("This AsyncAppender has been closed");
        }
        if (overflowPolicy == OverflowPolicy.BLOCK) {
            try {
                queue.put(event);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } else {
            if (!queue.offer(event)) {
                droppedCount.incrementAndGet();
            }
        }
    }

    public long droppedCount() {
        return droppedCount.get();
    }

    public int queueSize() {
        return queue.size();
    }

    private void drainLoop() {
        while (!closed || !queue.isEmpty()) {
            try {
                LogEvent event = queue.poll(100, TimeUnit.MILLISECONDS);
                if (event != null) {
                    delegate.append(event);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        try {
            workerThread.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
