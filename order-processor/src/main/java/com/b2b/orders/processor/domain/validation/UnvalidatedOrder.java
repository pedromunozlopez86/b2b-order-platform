package com.b2b.orders.processor.domain.validation;

import java.math.BigDecimal;
import java.util.List;

/** Datos tal como llegan del contrato, todavía sin validar (cualquier campo puede ser null). */
public record UnvalidatedOrder(
        String eventId,
        Long eventVersion,
        String occurredAt,
        String orderId,
        String market,
        String currency,
        String clientId,
        String channel,
        List<Item> items) {

    public record Item(String productId, Integer quantity, BigDecimal unitPrice) {
    }
}
