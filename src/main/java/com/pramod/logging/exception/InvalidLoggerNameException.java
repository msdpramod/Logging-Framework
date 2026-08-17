package com.pramod.logging.exception;

public class InvalidLoggerNameException extends RuntimeException {
    public InvalidLoggerNameException(String message) {
        super(message);
    }
}
