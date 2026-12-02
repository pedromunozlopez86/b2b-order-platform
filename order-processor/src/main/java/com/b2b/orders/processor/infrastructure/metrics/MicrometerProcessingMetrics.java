package com.b2b.orders.processor.infrastructure.metrics;

import com.b2b.orders.processor.application.error.ErrorCategory;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.domain.model.OrderStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;

/** Nombres en Prometheus: orders_processed_total, orders_duplicates_total, orders_dead_lettered_total, etc. */
public final class MicrometerProcessingMetrics implements ProcessingMetrics {

    private final MeterRegistry registry;

    public MicrometerProcessingMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void processed(OrderStatus status, Duration elapsed) {
        Counter.builder("orders.processed").description("Pedidos con decisión persistida")
                .tag("status", status.name()).register(registry).increment();
        Timer.builder("orders.processing").description("Tiempo desde la recepción hasta la persistencia")
                .tag("outcome", status.name()).publishPercentileHistogram().register(registry).record(elapsed);
    }

    @Override
    public void duplicate(DuplicateType type) {
        Counter.builder("orders.duplicates").description("Eventos ignorados por idempotencia")
                .tag("type", type.name()).register(registry).increment();
    }

    @Override
    public void deadLettered(ErrorCategory category) {
        Counter.builder("orders.dead.lettered").description("Eventos enviados a la DLT")
                .tag("category", category.name()).register(registry).increment();
    }

    @Override
    public void externalRetry(String dependency) {
        Counter.builder("orders.external.retries").description("Reintentos hacia APIs externas")
                .tag("dependency", dependency).register(registry).increment();
    }
}
