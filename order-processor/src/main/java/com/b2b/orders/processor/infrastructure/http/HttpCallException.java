package com.b2b.orders.processor.infrastructure.http;

import com.b2b.orders.processor.application.error.ExternalDependencyException.Kind;
import java.time.Duration;

/** Fallo de un intento HTTP individual, ya clasificado; el {@link RetryingExecutor} decide si reintenta. */
final class HttpCallException extends RuntimeException {

    private final Kind kind;
    private final Duration retryAfter;

    HttpCallException(Kind kind, String message, Duration retryAfter, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.retryAfter = retryAfter;
    }

    static HttpCallException transientFailure(String message, Throwable cause) {
        return new HttpCallException(Kind.TRANSIENT, message, null, cause);
    }

    static HttpCallException permanentFailure(String message, Throwable cause) {
        return new HttpCallException(Kind.PERMANENT, message, null, cause);
    }

    Kind kind() {
        return kind;
    }

    Duration retryAfter() {
        return retryAfter;
    }
}
