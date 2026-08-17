package com.pramod.logging.appender;

import com.pramod.logging.model.LogEvent;

public interface Appender {

    void append(LogEvent event);
}
