package com.b2b.orders.processor.infrastructure.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Configuración externalizada; si falta algo obligatorio, la aplicación no arranca (fail-fast). */
@Validated
@ConfigurationProperties("processor")
public record ProcessorProperties(
        @Valid @NotNull Endpoint clients,
        @Valid @NotNull Endpoint products,
        @Valid @NotNull Retry retry,
        @Valid @NotNull Topics topics,
        @Valid @NotNull Outbox outbox) {

    public record Endpoint(
            @NotBlank String baseUrl,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout,
            @Min(1) int maxParallelism) {
    }

    /** Un solo nivel de reintento para HTTP (propuesta §9): el error handler de Kafka no reintenta estos fallos. */
    public record Retry(
            @Min(1) int maxAttempts,
            @NotNull Duration initialBackoff,
            @DecimalMin("1.0") double multiplier,
            @NotNull Duration maxBackoff,
            @DecimalMin("0.0") @DecimalMax("1.0") double jitter,
            @NotNull Duration maxRetryAfter) {
    }

    public record Topics(@NotBlank String input, @NotBlank String output, @NotBlank String deadLetter) {
    }

    public record Outbox(
            @NotNull Duration relayInterval,
            @NotNull Duration lease,
            @NotNull Duration publishTimeout,
            @Min(1) int batchSize) {
    }
}
