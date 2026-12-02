package com.b2b.orders.processor.infrastructure.http;

import com.b2b.orders.processor.application.error.ExternalDependencyException;
import com.b2b.orders.processor.application.error.ExternalDependencyException.Kind;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.infrastructure.config.ProcessorProperties;
import java.time.Duration;
import java.util.Objects;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reintento acotado con backoff exponencial y jitter. Solo reintenta fallos TRANSIENT.
 * Un {@code Retry-After} mayor al tope configurado no se espera aquí: el fallo se agota como transitorio y el
 * redrive desde la DLT lo resuelve, en vez de retener la partición.
 */
public final class RetryingExecutor {

    private static final Logger log = LoggerFactory.getLogger(RetryingExecutor.class);

    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final ProcessorProperties.Retry policy;
    private final ProcessingMetrics metrics;
    private final Sleeper sleeper;
    private final DoubleSupplier random;

    public RetryingExecutor(ProcessorProperties.Retry policy, ProcessingMetrics metrics, Sleeper sleeper,
            DoubleSupplier random) {
        this.policy = Objects.requireNonNull(policy);
        this.metrics = Objects.requireNonNull(metrics);
        this.sleeper = Objects.requireNonNull(sleeper);
        this.random = Objects.requireNonNull(random);
    }

    public <T> T execute(String dependency, Supplier<T> call) {
        for (int attempt = 1; ; attempt++) {
            try {
                return call.get();
            } catch (HttpCallException e) {
                if (e.kind() == Kind.PERMANENT) {
                    throw new ExternalDependencyException(dependency, Kind.PERMANENT, attempt, e.getMessage(), e);
                }
                if (attempt >= policy.maxAttempts()) {
                    throw exhausted(dependency, attempt, e.getMessage(), e);
                }
                if (e.retryAfter() != null && e.retryAfter().compareTo(policy.maxRetryAfter()) > 0) {
                    throw exhausted(dependency, attempt,
                            e.getMessage() + " (Retry-After " + e.retryAfter().toSeconds() + "s exceeds local limit)", e);
                }
                Duration delay = delayFor(attempt, e.retryAfter());
                metrics.externalRetry(dependency);
                log.atWarn().addKeyValue("transition", "EXTERNAL_RETRY").addKeyValue("dependency", dependency)
                        .log("EXTERNAL_RETRY dependency={} attempt={} delayMs={} cause={}", dependency, attempt,
                                delay.toMillis(), e.getMessage());
                try {
                    sleeper.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw exhausted(dependency, attempt, "interrupted while backing off", ie);
                }
            }
        }
    }

    /** Exponencial con jitter ±{@code jitter}; nunca por debajo de un Retry-After aceptado. */
    Duration delayFor(int attempt, Duration retryAfter) {
        double base = Math.min(policy.initialBackoff().toMillis() * Math.pow(policy.multiplier(), attempt - 1),
                policy.maxBackoff().toMillis());
        double factor = 1 + policy.jitter() * (2 * random.getAsDouble() - 1);
        long millis = Math.round(base * factor);
        if (retryAfter != null) {
            millis = Math.max(millis, retryAfter.toMillis());
        }
        return Duration.ofMillis(millis);
    }

    private static ExternalDependencyException exhausted(String dependency, int attempts, String message, Throwable cause) {
        return new ExternalDependencyException(dependency, Kind.TRANSIENT, attempts, message, cause);
    }
}
