package com.b2b.orders.processor.domain.model;

import java.time.Instant;
import java.util.List;

/** Pedido válido. Solo se construye a través de {@code OrderValidator}. */
public record Order(
        String eventId,
        long eventVersion,
        Instant occurredAt,
        String orderId,
        Market market,
        Currency currency,
        String clientId,
        String channel,
        List<OrderItem> items) {

    public Order {
        items = List.copyOf(items);
    }

    public List<String> productIds() {
        return items.stream().map(OrderItem::productId).toList();
    }
}
