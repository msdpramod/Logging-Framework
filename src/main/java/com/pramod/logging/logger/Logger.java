package com.pramod.logging.logger;

import com.pramod.logging.appender.Appender;
import com.pramod.logging.model.LogEvent;
import com.pramod.logging.model.LogLevel;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Two hierarchy-walking behaviors that look similar but are
 * deliberately different, matching real Log4j/Logback/Python-logging
 * semantics:
 *
 * <ul>
 *   <li>{@link #effectiveLevel()} STOPS at the first ancestor (starting
 *       from itself) with an explicitly configured level - a more
 *       specific configuration always wins outright over a less
 *       specific one, never blends with it.</li>
 *   <li>{@link #collectAppenders()} ACCUMULATES every appender from
 *       every ancestor (starting from itself), continuing all the way
 *       up UNLESS a logger along the way has {@code additive=false},
 *       in which case that logger's own appenders are still included
 *       but the walk stops there - ancestors above it are never
 *       reached. A logger with {@code additive=false} and no
 *       appenders of its own can end up producing NO output at all
 *       for events at or below it, a real, sometimes-surprising
 *       Log4j/Logback configuration gotcha this deliberately
 *       reproduces rather than "fixes."</li>
 * </ul>
 *
 * <p>{@code explicitLevel}, {@code additive}, and the appender list use
 * lock-free structures ({@code volatile} fields, {@link CopyOnWriteArrayList})
 * rather than a lock - deliberately, since actual logging calls are
 * the hot path a logging framework most needs to keep cheap, and
 * configuration (setting levels, adding appenders) happens rarely by
 * comparison. This is a different trade-off than most of this
 * series' "just synchronize the whole thing" defaults, chosen because
 * the read/write frequency imbalance here is unusually extreme.
 */
public final class Logger {

    private final String name;
    private final Logger parent;
    private volatile LogLevel explicitLevel;
    private volatile boolean additive = true;
    private final List<Appender> ownAppenders = new CopyOnWriteArrayList<>();

    Logger(String name, Logger parent) {
        this.name = name;
        this.parent = parent;
    }

    public String name() {
        return name;
    }

    public void setLevel(LogLevel level) {
        this.explicitLevel = level;
    }

    public LogLevel explicitLevel() {
        return explicitLevel;
    }

    public void setAdditive(boolean additive) {
        this.additive = additive;
    }

    public boolean isAdditive() {
        return additive;
    }

    public void addAppender(Appender appender) {
        ownAppenders.add(appender);
    }

    public LogLevel effectiveLevel() {
        Logger current = this;
        while (current != null) {
            if (current.explicitLevel != null) {
                return current.explicitLevel;
            }
            current = current.parent;
        }
        throw new IllegalStateException("No explicit level found anywhere up the chain - ROOT should always have one");
    }

    public boolean isEnabledFor(LogLevel level) {
        return level.ordinal() >= effectiveLevel().ordinal();
    }

    public void log(LogLevel level, String message) {
        if (!isEnabledFor(level)) {
            return;
        }
        LogEvent event = new LogEvent(name, level, message, Instant.now(), Thread.currentThread().getName());
        for (Appender appender : collectAppenders()) {
            appender.append(event);
        }
    }

    public void trace(String message) {
        log(LogLevel.TRACE, message);
    }

    public void debug(String message) {
        log(LogLevel.DEBUG, message);
    }

    public void info(String message) {
        log(LogLevel.INFO, message);
    }

    public void warn(String message) {
        log(LogLevel.WARN, message);
    }

    public void error(String message) {
        log(LogLevel.ERROR, message);
    }

    private List<Appender> collectAppenders() {
        List<Appender> result = new ArrayList<>();
        Logger current = this;
        while (current != null) {
            result.addAll(current.ownAppenders);
            if (!current.additive) {
                break;
            }
            current = current.parent;
        }
        return result;
    }
}
