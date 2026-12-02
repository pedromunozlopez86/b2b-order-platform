package com.b2b.orders.processor.application.port.out;

/** Intenta publicar ya un evento comprometido en el outbox. Best effort: si falla, lo publica el relay. */
public interface OutboxDispatcher {
    void dispatch(String outboundEventId);
}
