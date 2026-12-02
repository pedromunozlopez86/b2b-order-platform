package com.b2b.orders.processor.application.error;

/** Fallo que no admite reintento local: el listener lo envía a la DLT con su categoría y sus intentos. */
public abstract sealed class ProcessingException extends RuntimeException
        permits TechnicalFailureException, VersionConflictException {

    private final ErrorCategory category;
    private final int attempts;
    private final String component;

    protected ProcessingException(ErrorCategory category, int attempts, String component, String message, Throwable cause) {
        super(message, cause);
        this.category = category;
        this.attempts = attempts;
        this.component = component;
    }

    public ErrorCategory category() {
        return category;
    }

    public int attempts() {
        return attempts;
    }

    public String component() {
        return component;
    }
}
