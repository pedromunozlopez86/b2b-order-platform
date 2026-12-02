package com.b2b.orders.processor.application.model;

import com.b2b.orders.processor.domain.model.Currency;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.OrderStatus;
import com.b2b.orders.processor.domain.model.Rejection;
import com.b2b.orders.processor.domain.pricing.OrderTotals;
import java.time.Instant;

/**
 * Evento de salida (contracts/events/orders.processed.v1.schema.json). El eventId se genera una sola vez y viaja
 * en el outbox: un reenvío produce exactamente el mismo evento y el consumidor puede deduplicar.
 */
public record OrderProcessedEvent(
        String eventId,
        long eventVersion,
        Instant occurredAt,
        String sourceEventId,
        String orderId,
        OrderStatus status,
        Market market,
        Currency currency,
        OrderTotals totals,
        Rejection reason) {

    public OrderProcessedEvent {
        if (!status.isBusinessDecision()) {
            throw new IllegalArgumentException("only APPROVED or REJECTED are published");
        }
    }
}
