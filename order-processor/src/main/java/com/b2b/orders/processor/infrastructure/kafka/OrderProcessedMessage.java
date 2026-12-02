package com.b2b.orders.processor.infrastructure.kafka;

import com.b2b.orders.processor.application.model.OrderProcessedEvent;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;

/** DTO externo de orders.processed.v1: totals y reason se serializan como null explícito (el esquema los exige). */
@JsonInclude(JsonInclude.Include.ALWAYS)
record OrderProcessedMessage(
        String eventId,
        long eventVersion,
        Instant occurredAt,
        String sourceEventId,
        String orderId,
        String status,
        String market,
        String currency,
        Totals totals,
        Reason reason) {

    record Totals(BigDecimal grossSubtotal, BigDecimal discount, BigDecimal netSubtotal, BigDecimal tax,
            BigDecimal grandTotal) {
    }

    record Reason(String code, String message) {
    }

    static OrderProcessedMessage from(OrderProcessedEvent e) {
        Totals totals = e.totals() == null ? null : new Totals(e.totals().grossSubtotal(), e.totals().discount(),
                e.totals().netSubtotal(), e.totals().tax(), e.totals().grandTotal());
        Reason reason = e.reason() == null ? null : new Reason(e.reason().code().name(), e.reason().message());
        return new OrderProcessedMessage(e.eventId(), e.eventVersion(), e.occurredAt(), e.sourceEventId(), e.orderId(),
                e.status().name(), e.market().name(), e.currency().name(), totals, reason);
    }
}
