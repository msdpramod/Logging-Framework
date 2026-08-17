package com.pramod.logging.model;

import java.time.Instant;

public record LogEvent(String loggerName, LogLevel level, String message, Instant timestamp, String threadName) {
}
