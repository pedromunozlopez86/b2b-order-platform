package com.b2b.orders.processor.infrastructure.kafka;

import com.b2b.orders.processor.domain.validation.UnvalidatedOrder;
import java.math.BigDecimal;
import java.util.List;

/** DTO externo de orders.created.v1. Tipos "boxed": la validación de obligatorios la hace el dominio. */
record OrderCreatedMessage(
        String eventId,
        Long eventVersion,
        String occurredAt,
        String orderId,
        String market,
        String currency,
        String clientId,
        String channel,
        List<Item> items) {

    record Item(String productId, Integer quantity, BigDecimal unitPrice) {
    }

    UnvalidatedOrder toUnvalidated() {
        return new UnvalidatedOrder(eventId, eventVersion, occurredAt, orderId, market, currency, clientId, channel,
                items == null ? null : items.stream()
                        .map(i -> i == null ? null : new UnvalidatedOrder.Item(i.productId(), i.quantity(), i.unitPrice()))
                        .toList());
    }
}
