package com.pramod.logging.exception;

public class AppenderClosedException extends RuntimeException {
    public AppenderClosedException(String message) {
        super(message);
    }
}
