package com.pramod.logging.appender;

import com.pramod.logging.model.LogEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class InMemoryAppender implements Appender {

    private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void append(LogEvent event) {
        events.add(event);
    }

    public List<LogEvent> events() {
        return List.copyOf(events);
    }
}
