package com.b2b.orders.processor.infrastructure.mongo;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Evento de salida comprometido junto al pedido. _id = eventId de salida (estable entre reenvíos). */
@Document(OutboxDocument.COLLECTION)
public record OutboxDocument(
        @Id String id,
        String aggregateId,
        String topic,
        String key,
        String payload,
        String status,
        int attempts,
        Instant createdAt,
        Instant nextAttemptAt,
        Instant lockedUntil,
        String lastError,
        Instant publishedAt) {

    public static final String COLLECTION = "outbox";
    public static final String PENDING = "PENDING";
    public static final String PUBLISHED = "PUBLISHED";

    public static OutboxDocument pending(String id, String aggregateId, String topic, String payload, Instant now) {
        return new OutboxDocument(id, aggregateId, topic, aggregateId, payload, PENDING, 0, now, now, null, null, null);
    }
}
