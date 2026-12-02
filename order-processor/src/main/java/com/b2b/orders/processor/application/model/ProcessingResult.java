package com.b2b.orders.processor.application.model;

import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.OrderStatus;
import com.b2b.orders.processor.domain.model.Rejection;
import com.b2b.orders.processor.domain.pricing.PricedOrder;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** Todo lo que se persiste de una decisión, en una sola unidad atómica. */
public record ProcessingResult(
        Order order,
        OrderStatus status,
        Client client,
        PricedOrder pricing,
        Rejection rejection,
        FailureDetail failure,
        OrderProcessedEvent outboundEvent,
        Instant processedAt) {

    public ProcessingResult {
        Objects.requireNonNull(order, "order");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(processedAt, "processedAt");
        if (status.isBusinessDecision() != (outboundEvent != null)) {
            throw new IllegalArgumentException("business decisions (and only them) carry an outbound event");
        }
    }

    public static ProcessingResult approved(Order order, Client client, PricedOrder pricing, OrderProcessedEvent event,
            Instant at) {
        return new ProcessingResult(order, OrderStatus.APPROVED, client, pricing, null, null, event, at);
    }

    public static ProcessingResult rejected(Order order, Client client, Rejection rejection, OrderProcessedEvent event,
            Instant at) {
        return new ProcessingResult(order, OrderStatus.REJECTED, client, null, rejection, null, event, at);
    }

    public static ProcessingResult technicalFailure(Order order, Client client, FailureDetail failure, Instant at) {
        return new ProcessingResult(order, OrderStatus.TECHNICAL_FAILURE, client, null, null, failure, null, at);
    }

    public Optional<OrderProcessedEvent> outbound() {
        return Optional.ofNullable(outboundEvent);
    }
}
