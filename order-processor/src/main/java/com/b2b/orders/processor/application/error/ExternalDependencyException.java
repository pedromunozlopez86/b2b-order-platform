package com.b2b.orders.processor.application.error;

/** Una dependencia externa no dio una respuesta definitiva (404 no es un error: es una respuesta). */
public final class ExternalDependencyException extends RuntimeException {

    public enum Kind { TRANSIENT, PERMANENT }

    private final String dependency;
    private final Kind kind;
    private final int attempts;

    public ExternalDependencyException(String dependency, Kind kind, int attempts, String message, Throwable cause) {
        super(message, cause);
        this.dependency = dependency;
        this.kind = kind;
        this.attempts = attempts;
    }

    public String dependency() {
        return dependency;
    }

    public Kind kind() {
        return kind;
    }

    public int attempts() {
        return attempts;
    }
}
