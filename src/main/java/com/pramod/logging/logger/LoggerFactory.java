package com.pramod.logging.logger;

import com.pramod.logging.exception.InvalidLoggerNameException;
import com.pramod.logging.model.LogLevel;

import java.util.HashMap;
import java.util.Map;

/**
 * Auto-creates loggers on first request, including any missing
 * ancestors, matching real logging frameworks (Log4j, SLF4J, Python's
 * {@code logging} module all do this). Deliberately does NOT use
 * {@code Map.computeIfAbsent} for this: building an ancestor chain
 * requires calling back into the same lookup for the parent name,
 * and recursively mutating the same map from inside a
 * {@code computeIfAbsent} mapping function is undefined behavior for
 * {@code ConcurrentHashMap} and a real correctness hazard even behind
 * an external lock. {@link #getOrCreate} instead uses a plain
 * get-then-put pattern, with the whole public entry point
 * {@code synchronized} so the recursive tree-building stays atomic.
 */
public final class LoggerFactory {

    private final Map<String, Logger> loggersByName = new HashMap<>();
    private final Logger root;

    public LoggerFactory() {
        root = new Logger("ROOT", null);
        root.setLevel(LogLevel.INFO);
        loggersByName.put("ROOT", root);
    }

    public synchronized Logger root() {
        return root;
    }

    public synchronized Logger getLogger(String name) {
        if (name == null || name.isBlank()) {
            throw new InvalidLoggerNameException("Logger name must not be blank");
        }
        if (name.equals("ROOT")) {
            return root;
        }
        return getOrCreate(name);
    }

    private Logger getOrCreate(String name) {
        Logger existing = loggersByName.get(name);
        if (existing != null) {
            return existing;
        }
        String parentName = parentNameOf(name);
        Logger parent = (parentName == null) ? root : getOrCreate(parentName);
        Logger logger = new Logger(name, parent);
        loggersByName.put(name, logger);
        return logger;
    }

    private String parentNameOf(String name) {
        int lastDot = name.lastIndexOf('.');
        return lastDot == -1 ? null : name.substring(0, lastDot);
    }
}
