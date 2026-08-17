package com.pramod.logging.format;

import com.pramod.logging.model.LogEvent;

public interface LogFormatter {

    String format(LogEvent event);
}
