package com.b2b.orders.processor.application.model;

import com.b2b.orders.processor.domain.model.OrderStatus;

/** Resultado de un evento que terminó sin ir a la DLT. */
public record ProcessingOutcome(Type type, String orderId, OrderStatus status, String outboundEventId) {

    public enum Type { PROCESSED, DUPLICATE, STALE }

    public static ProcessingOutcome processed(String orderId, OrderStatus status, String outboundEventId) {
        return new ProcessingOutcome(Type.PROCESSED, orderId, status, outboundEventId);
    }

    public static ProcessingOutcome ignored(Type type, String orderId) {
        return new ProcessingOutcome(type, orderId, null, null);
    }
}
