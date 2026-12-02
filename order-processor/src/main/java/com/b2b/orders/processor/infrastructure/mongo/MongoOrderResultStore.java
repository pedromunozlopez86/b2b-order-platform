package com.b2b.orders.processor.infrastructure.mongo;

import static org.springframework.data.mongodb.core.query.Criteria.where;

import com.b2b.orders.processor.application.model.OrderProcessedEvent;
import com.b2b.orders.processor.application.model.ProcessingResult;
import com.b2b.orders.processor.application.port.out.OrderResultStore;
import com.b2b.orders.processor.application.port.out.StoreVerdict;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.OrderStatus;
import com.b2b.orders.processor.infrastructure.kafka.EventJson;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Persistencia idempotente en una transacción multi-documento (propuesta §6, ADR 002):
 * inbox (eventId único) → upsert condicional por eventVersion → outbox. Nunca "exists + save".
 */
public final class MongoOrderResultStore implements OrderResultStore {

    private static final Logger log = LoggerFactory.getLogger(MongoOrderResultStore.class);

    private final MongoTemplate mongo;
    private final TransactionTemplate tx;
    private final EventJson json;
    private final String outputTopic;
    private final int maxTransactionAttempts;

    public MongoOrderResultStore(MongoTemplate mongo, TransactionTemplate tx, EventJson json, String outputTopic,
            int maxTransactionAttempts) {
        this.mongo = mongo;
        this.tx = tx;
        this.json = json;
        this.outputTopic = outputTopic;
        this.maxTransactionAttempts = maxTransactionAttempts;
    }

    @Override
    public StoreVerdict precheck(Order order) {
        if (mongo.exists(Query.query(where("_id").is(order.eventId())), InboxDocument.class)) {
            return StoreVerdict.of(StoreVerdict.Kind.DUPLICATE, order.eventId(), order.eventVersion());
        }
        OrderDocument current = mongo.findById(order.orderId(), OrderDocument.class);
        if (current == null) {
            return StoreVerdict.accepted();
        }
        StoreVerdict verdict = classify(order, current);
        // El mismo evento puede volver a intentar un TECHNICAL_FAILURE propio (redrive).
        boolean ownTechnicalFailure = verdict.kind() == StoreVerdict.Kind.DUPLICATE
                && OrderStatus.TECHNICAL_FAILURE.name().equals(current.status());
        return ownTechnicalFailure ? StoreVerdict.accepted() : verdict;
    }

    @Override
    public StoreVerdict save(ProcessingResult result) {
        Order order = result.order();
        for (int attempt = 1; ; attempt++) {
            try {
                tx.executeWithoutResult(status -> write(result));
                return StoreVerdict.accepted();
            } catch (InboxConflict e) {
                return StoreVerdict.of(StoreVerdict.Kind.DUPLICATE, order.eventId(), order.eventVersion());
            } catch (OrderNotApplicable e) {
                OrderDocument current = mongo.findById(order.orderId(), OrderDocument.class);
                if (current == null && attempt < maxTransactionAttempts) {
                    // Lo borraron entre medio (solo a mano): se reintenta como si fuera nuevo.
                    continue;
                }
                if (current == null) {
                    throw new IllegalStateException("order " + order.orderId() + " vanished while being written");
                }
                return classify(order, current);
            } catch (RuntimeException e) {
                if (!MongoErrors.isTransientTransactionFailure(e) || attempt >= maxTransactionAttempts) {
                    throw e;
                }
                log.atDebug().log("transaction write conflict on order {} (attempt {}), retrying", order.orderId(), attempt);
                backoff(attempt);
            }
        }
    }

    private void write(ProcessingResult result) {
        Order order = result.order();
        boolean decision = result.status().isBusinessDecision();
        if (decision) {
            try {
                mongo.insert(new InboxDocument(order.eventId(), order.orderId(), order.eventVersion(),
                        result.status().name(), result.processedAt()));
            } catch (DuplicateKeyException e) {
                throw new InboxConflict();
            }
        }
        Query applicable = Query.query(where("_id").is(order.orderId()).orOperator(
                where("eventVersion").lt(order.eventVersion()),
                new Criteria().andOperator(
                        where("eventVersion").is(order.eventVersion()),
                        where("sourceEventId").is(order.eventId()),
                        where("status").is(OrderStatus.TECHNICAL_FAILURE.name()))));
        try {
            mongo.findAndReplace(applicable, OrderDocumentMapper.toDocument(result),
                    FindAndReplaceOptions.options().upsert().returnNew());
        } catch (DuplicateKeyException e) {
            // El filtro no coincidió y el upsert chocó con el _id existente.
            throw new OrderNotApplicable();
        }
        if (decision) {
            OrderProcessedEvent event = result.outboundEvent();
            mongo.insert(OutboxDocument.pending(event.eventId(), order.orderId(), outputTopic,
                    json.writeOrderProcessed(event), result.processedAt()));
        }
    }

    private static StoreVerdict classify(Order order, OrderDocument current) {
        if (current.eventVersion() > order.eventVersion()) {
            return StoreVerdict.of(StoreVerdict.Kind.STALE, current.sourceEventId(), current.eventVersion());
        }
        if (current.eventVersion() == order.eventVersion()) {
            StoreVerdict.Kind kind = current.sourceEventId().equals(order.eventId()) ? StoreVerdict.Kind.DUPLICATE
                    : StoreVerdict.Kind.CONFLICT;
            return StoreVerdict.of(kind, current.sourceEventId(), current.eventVersion());
        }
        return StoreVerdict.accepted();
    }

    private static void backoff(int attempt) {
        long millis = Math.min(200, 10L << attempt) + ThreadLocalRandom.current().nextLong(10);
        try {
            Thread.sleep(Duration.ofMillis(millis));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while retrying a transaction", ie);
        }
    }

    /** Marcadores internos: abortan la transacción (rollback) y se traducen a un veredicto. */
    private static final class InboxConflict extends RuntimeException {
        InboxConflict() {
            super(null, null, false, false);
        }
    }

    private static final class OrderNotApplicable extends RuntimeException {
        OrderNotApplicable() {
            super(null, null, false, false);
        }
    }
}
