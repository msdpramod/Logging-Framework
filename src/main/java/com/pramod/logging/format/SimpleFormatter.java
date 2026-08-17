package com.pramod.logging.format;

import com.pramod.logging.model.LogEvent;

public final class SimpleFormatter implements LogFormatter {

    @Override
    public String format(LogEvent event) {
        return "[" + event.timestamp() + "] " + event.level() + " [" + event.threadName() + "] "
                + event.loggerName() + " - " + event.message();
    }
}
