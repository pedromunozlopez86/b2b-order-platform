package com.b2b.orders.processor.infrastructure.mongo;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Marca de evento aplicado: _id = eventId. Su unicidad es la garantía de idempotencia por evento. */
@Document(InboxDocument.COLLECTION)
public record InboxDocument(@Id String eventId, String orderId, long eventVersion, String outcome, Instant processedAt) {

    public static final String COLLECTION = "processed_events";
}
