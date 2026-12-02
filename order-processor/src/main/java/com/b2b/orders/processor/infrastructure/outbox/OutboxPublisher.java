package com.b2b.orders.processor.infrastructure.outbox;

import static org.springframework.data.mongodb.core.query.Criteria.where;

import com.b2b.orders.processor.application.port.out.OutboxDispatcher;
import com.b2b.orders.processor.infrastructure.mongo.OutboxDocument;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Publica el outbox en Kafka. Camino rápido: {@link #dispatch} justo después del commit. Camino de recuperación:
 * {@link #relayPending} periódico. Ambos reclaman el documento con un lease atómico (findAndModify sobre
 * lockedUntil), así que es seguro con varias instancias. Entrega at-least-once con el mismo eventId.
 */
public final class OutboxPublisher implements OutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final Duration MAX_BACKOFF = Duration.ofMinutes(5);

    private final MongoTemplate mongo;
    private final KafkaTemplate<byte[], byte[]> kafka;
    private final Clock clock;
    private final Duration lease;
    private final Duration publishTimeout;
    private final int batchSize;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong oldestPendingSeconds = new AtomicLong();

    public OutboxPublisher(MongoTemplate mongo, KafkaTemplate<byte[], byte[]> kafka, Clock clock, Duration lease,
            Duration publishTimeout, int batchSize) {
        this.mongo = mongo;
        this.kafka = kafka;
        this.clock = clock;
        this.lease = lease;
        this.publishTimeout = publishTimeout;
        this.batchSize = batchSize;
    }

    @Override
    public void dispatch(String outboundEventId) {
        OutboxDocument claimed = claim(outboundEventId);
        if (claimed != null) {
            publish(claimed);
        }
    }

    /** @return cuántos eventos publicó en esta pasada. */
    public int relayPending() {
        Instant now = clock.instant();
        Query due = Query.query(where("status").is(OutboxDocument.PENDING).and("nextAttemptAt").lte(now))
                .with(Sort.by("createdAt")).limit(batchSize);
        List<OutboxDocument> candidates = mongo.find(due, OutboxDocument.class);
        int published = 0;
        for (OutboxDocument candidate : candidates) {
            OutboxDocument claimed = claim(candidate.id());
            if (claimed == null) {
                continue;
            }
            try {
                publish(claimed);
                published++;
            } catch (RuntimeException e) {
                // ya quedó registrado en el documento; se sigue con el resto del lote
            }
        }
        refreshGauges();
        return published;
    }

    public long pendingCount() {
        return pending.get();
    }

    public long oldestPendingSeconds() {
        return oldestPendingSeconds.get();
    }

    private OutboxDocument claim(String id) {
        Instant now = clock.instant();
        Query claimable = Query.query(where("_id").is(id).and("status").is(OutboxDocument.PENDING)
                .and("lockedUntil").not().gte(now));
        return mongo.findAndModify(claimable, Update.update("lockedUntil", now.plus(lease)),
                FindAndModifyOptions.options().returnNew(true), OutboxDocument.class);
    }

    private void publish(OutboxDocument doc) {
        ProducerRecord<byte[], byte[]> record = new ProducerRecord<>(doc.topic(),
                doc.key().getBytes(StandardCharsets.UTF_8), doc.payload().getBytes(StandardCharsets.UTF_8));
        record.headers().add("x-event-id", doc.id().getBytes(StandardCharsets.UTF_8));
        try {
            kafka.send(record).get(publishTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            recordFailure(doc, e);
            throw new OutboxPublicationException(doc.id(), e);
        }
        mongo.updateFirst(Query.query(where("_id").is(doc.id())),
                new Update().set("status", OutboxDocument.PUBLISHED).set("publishedAt", clock.instant())
                        .unset("lockedUntil").unset("lastError"),
                OutboxDocument.class);
        log.atInfo().addKeyValue("transition", "ORDER_PUBLISHED").addKeyValue("orderId", doc.aggregateId())
                .addKeyValue("outboundEventId", doc.id())
                .log("ORDER_PUBLISHED topic={} attempts={}", doc.topic(), doc.attempts() + 1);
    }

    private void recordFailure(OutboxDocument doc, Exception e) {
        int attempts = doc.attempts() + 1;
        long backoffMillis = Math.min(MAX_BACKOFF.toMillis(), 1000L << Math.min(attempts, 20));
        String cause = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        mongo.updateFirst(Query.query(where("_id").is(doc.id())),
                new Update().set("attempts", attempts)
                        .set("nextAttemptAt", clock.instant().plusMillis(backoffMillis))
                        .set("lastError", cause.length() > 500 ? cause.substring(0, 500) : cause)
                        .unset("lockedUntil"),
                OutboxDocument.class);
        log.atWarn().addKeyValue("transition", "ORDER_PUBLISH_FAILED").addKeyValue("orderId", doc.aggregateId())
                .addKeyValue("outboundEventId", doc.id())
                .log("ORDER_PUBLISH_FAILED attempts={} nextRetryInMs={} cause={}", attempts, backoffMillis, cause);
    }

    private void refreshGauges() {
        Query pendingQuery = Query.query(where("status").is(OutboxDocument.PENDING));
        pending.set(mongo.count(pendingQuery, OutboxDocument.class));
        Query oldest = Query.query(where("status").is(OutboxDocument.PENDING)).with(Sort.by("createdAt")).limit(1);
        OutboxDocument first = mongo.findOne(oldest, OutboxDocument.class);
        oldestPendingSeconds.set(first == null ? 0 : Duration.between(first.createdAt(), clock.instant()).toSeconds());
    }

    public static final class OutboxPublicationException extends RuntimeException {
        OutboxPublicationException(String id, Throwable cause) {
            super("could not publish outbox event " + id + ": " + cause, cause);
        }
    }
}
