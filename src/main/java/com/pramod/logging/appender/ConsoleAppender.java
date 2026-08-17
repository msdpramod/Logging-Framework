package com.pramod.logging.appender;

import com.pramod.logging.format.LogFormatter;
import com.pramod.logging.format.SimpleFormatter;
import com.pramod.logging.model.LogEvent;

import java.io.PrintStream;

public final class ConsoleAppender implements Appender {

    private final PrintStream out;
    private final LogFormatter formatter;

    public ConsoleAppender() {
        this(System.out, new SimpleFormatter());
    }

    public ConsoleAppender(PrintStream out, LogFormatter formatter) {
        this.out = out;
        this.formatter = formatter;
    }

    @Override
    public synchronized void append(LogEvent event) {
        out.println(formatter.format(event));
    }
}
