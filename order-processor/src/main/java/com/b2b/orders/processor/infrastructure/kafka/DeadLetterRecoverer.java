package com.b2b.orders.processor.infrastructure.kafka;

import com.b2b.orders.processor.application.error.ErrorCategory;
import com.b2b.orders.processor.application.error.ProcessingException;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.domain.validation.InvalidOrderException;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.ListenerExecutionFailedException;

/**
 * Envía el mensaje a orders.processing.dlt con los bytes y la key originales y la metadata del contrato
 * (contracts/events/dlt-headers.md). Si la publicación falla, la excepción vuelve al error handler y el offset
 * no se confirma: el mensaje no se pierde.
 */
public final class DeadLetterRecoverer implements ConsumerRecordRecoverer {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterRecoverer.class);
    private static final int MAX_CAUSE_LENGTH = 500;
    private static final String COMPONENT = "order-processor";

    private final DeadLetterPublishingRecoverer delegate;
    private final EventJson json;
    private final ProcessingMetrics metrics;
    private final Clock clock;
    private final int persistenceAttempts;

    public DeadLetterRecoverer(KafkaOperations<?, ?> kafka, String deadLetterTopic, EventJson json,
            ProcessingMetrics metrics, Clock clock, int persistenceAttempts) {
        this.json = json;
        this.metrics = metrics;
        this.clock = clock;
        this.persistenceAttempts = persistenceAttempts;
        // Partición -1: la elige el partitioner por key (orderId), igual que en el tópico de origen.
        this.delegate = new DeadLetterPublishingRecoverer(kafka, (r, e) -> new TopicPartition(deadLetterTopic, -1));
        this.delegate.excludeHeader(DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_STACKTRACE);
        this.delegate.setHeadersFunction(this::metadataHeaders);
    }

    @Override
    public void accept(ConsumerRecord<?, ?> record, Exception exception) {
        Exception cause = unwrap(exception);
        delegate.accept(record, cause);
        Failure failure = classify(cause);
        metrics.deadLettered(failure.category());
        Ids ids = ids(record);
        log.atError().addKeyValue("transition", "ORDER_DEAD_LETTERED")
                .addKeyValue("orderId", ids.orderId()).addKeyValue("eventId", ids.eventId())
                .addKeyValue("errorCategory", failure.category().name())
                .log("ORDER_DEAD_LETTERED category={} attempts={} source={}-{}@{} cause={}", failure.category(),
                        failure.attempts(), record.topic(), record.partition(), record.offset(), failure.cause());
    }

    Headers metadataHeaders(ConsumerRecord<?, ?> record, Exception exception) {
        Failure failure = classify(exception);
        Ids ids = ids(record);
        RecordHeaders headers = new RecordHeaders();
        add(headers, "x-error-category", failure.category().name());
        add(headers, "x-error-cause", failure.cause());
        add(headers, "x-attempts", Integer.toString(failure.attempts()));
        add(headers, "x-order-id", ids.orderId());
        add(headers, "x-event-id", ids.eventId());
        add(headers, "x-event-version", ids.eventVersion());
        add(headers, "x-failed-at", clock.instant().toString());
        add(headers, "x-component", failure.component());
        return headers;
    }

    Failure classify(Throwable error) {
        return switch (error) {
            case InvalidMessageException e -> new Failure(ErrorCategory.VALIDATION_ERROR, 1, COMPONENT, cause(e));
            case InvalidOrderException e -> new Failure(ErrorCategory.VALIDATION_ERROR, 1, COMPONENT, cause(e));
            case ProcessingException e -> new Failure(e.category(), e.attempts(), e.component(), cause(e));
            case DataAccessException e -> new Failure(ErrorCategory.PERSISTENCE_ERROR, persistenceAttempts,
                    COMPONENT + "/mongodb", cause(e));
            case com.mongodb.MongoException e -> new Failure(ErrorCategory.PERSISTENCE_ERROR, persistenceAttempts,
                    COMPONENT + "/mongodb", cause(e));
            default -> new Failure(ErrorCategory.UNEXPECTED_ERROR, 1, COMPONENT, cause(error));
        };
    }

    private Ids ids(ConsumerRecord<?, ?> record) {
        Optional<JsonNode> tree = record.value() instanceof byte[] bytes ? json.tryReadTree(bytes) : Optional.empty();
        String key = record.key() instanceof byte[] k ? new String(k, StandardCharsets.UTF_8) : null;
        String orderId = tree.map(t -> text(t, "orderId")).orElse(null);
        return new Ids(orderId != null ? orderId : key, tree.map(t -> text(t, "eventId")).orElse(null),
                tree.map(t -> text(t, "eventVersion")).orElse(null));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() || v.isContainerNode() ? null : v.asText();
    }

    private static Exception unwrap(Exception e) {
        Throwable current = e;
        while (current instanceof ListenerExecutionFailedException && current.getCause() instanceof Exception inner) {
            current = inner;
        }
        return (Exception) current;
    }

    private static String cause(Throwable e) {
        String text = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        return text.length() <= MAX_CAUSE_LENGTH ? text : text.substring(0, MAX_CAUSE_LENGTH);
    }

    private static void add(Headers headers, String name, String value) {
        if (value != null) {
            headers.add(name, value.getBytes(StandardCharsets.UTF_8));
        }
    }

    record Failure(ErrorCategory category, int attempts, String component, String cause) {
    }

    private record Ids(String orderId, String eventId, String eventVersion) {
    }
}
