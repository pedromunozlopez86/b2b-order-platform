package com.b2b.orders.processor.infrastructure.mongo;

import java.time.Duration;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexOperations;

/**
 * order-processor es el owner del esquema: crea colecciones e índices al arrancar (idempotente).
 * Mismo contenido que infra/mongo/init.js. Las colecciones deben existir antes de usarlas en transacciones.
 */
public final class MongoIndexes {

    static final Duration INBOX_TTL = Duration.ofDays(30);
    static final Duration PUBLISHED_OUTBOX_TTL = Duration.ofDays(7);

    private MongoIndexes() {
    }

    public static void ensure(MongoTemplate mongo) {
        for (String c : new String[] {OrderDocument.COLLECTION, InboxDocument.COLLECTION, OutboxDocument.COLLECTION}) {
            if (!mongo.collectionExists(c)) {
                try {
                    mongo.createCollection(c);
                } catch (org.springframework.dao.DataAccessException alreadyCreatedByAnotherInstance) {
                    // carrera benigna entre instancias que arrancan a la vez
                }
            }
        }
        IndexOperations orders = mongo.indexOps(OrderDocument.COLLECTION);
        orders.ensureIndex(new Index().on("status", Sort.Direction.ASC).on("processedAt", Sort.Direction.DESC)
                .named("status_processedAt"));

        IndexOperations inbox = mongo.indexOps(InboxDocument.COLLECTION);
        inbox.ensureIndex(new Index().on("processedAt", Sort.Direction.ASC).expire(INBOX_TTL).named("ttl_processedAt"));
        inbox.ensureIndex(new Index().on("orderId", Sort.Direction.ASC).named("orderId"));

        IndexOperations outbox = mongo.indexOps(OutboxDocument.COLLECTION);
        outbox.ensureIndex(new Index().on("status", Sort.Direction.ASC).on("nextAttemptAt", Sort.Direction.ASC)
                .named("status_nextAttemptAt"));
        outbox.ensureIndex(new Index().on("aggregateId", Sort.Direction.ASC).named("aggregateId"));
        outbox.ensureIndex(new Index().on("publishedAt", Sort.Direction.ASC).expire(PUBLISHED_OUTBOX_TTL)
                .named("ttl_publishedAt"));
    }

}
