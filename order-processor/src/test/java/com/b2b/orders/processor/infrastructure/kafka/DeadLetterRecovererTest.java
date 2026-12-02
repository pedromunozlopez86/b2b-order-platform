package com.b2b.orders.processor.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.b2b.orders.processor.application.error.ErrorCategory;
import com.b2b.orders.processor.application.error.ExternalDependencyException;
import com.b2b.orders.processor.application.error.TechnicalFailureException;
import com.b2b.orders.processor.application.error.VersionConflictException;
import com.b2b.orders.processor.application.model.FailureDetail;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.domain.validation.InvalidOrderException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.KafkaOperations;

class DeadLetterRecovererTest {

    private final DeadLetterRecoverer recoverer = new DeadLetterRecoverer(mock(KafkaOperations.class),
            "orders.processing.dlt", new EventJson(), mock(ProcessingMetrics.class),
            Clock.fixed(Instant.parse("2026-05-01T12:00:00Z"), ZoneOffset.UTC), 3);

    @Test
    void transientFailureCarriesTheAttemptsAndTheFailingDependency() {
        var cause = new TechnicalFailureException(FailureDetail.of(new ExternalDependencyException("clients-api",
                ExternalDependencyException.Kind.TRANSIENT, 3, "HTTP 503", null)));

        Map<String, String> headers = headers(record("""
                {"eventId":"E-1","eventVersion":3,"orderId":"ORD-1"}"""), cause);

        assertThat(headers).containsEntry("x-error-category", "EXTERNAL_TRANSIENT")
                .containsEntry("x-attempts", "3")
                .containsEntry("x-component", "order-processor/clients-api")
                .containsEntry("x-order-id", "ORD-1")
                .containsEntry("x-event-id", "E-1")
                .containsEntry("x-event-version", "3")
                .containsEntry("x-failed-at", "2026-05-01T12:00:00Z");
    }

    @Test
    void unparseableMessageStillGetsCategoryAndTheKeyAsOrderId() {
        Map<String, String> headers = headers(record("not json"), new InvalidMessageException("malformed JSON"));

        assertThat(headers).containsEntry("x-error-category", "VALIDATION_ERROR")
                .containsEntry("x-attempts", "1")
                .containsEntry("x-order-id", "ORD-KEY")
                .doesNotContainKeys("x-event-id", "x-event-version");
    }

    @Test
    void classifiesEachFailureFamily() {
        assertThat(recoverer.classify(new InvalidOrderException(List.of("items is required"))).category())
                .isEqualTo(ErrorCategory.VALIDATION_ERROR);
        assertThat(recoverer.classify(new VersionConflictException("ORD-1", 3, "E-1", "E-2")).category())
                .isEqualTo(ErrorCategory.VERSION_CONFLICT);
        var persistence = recoverer.classify(new DataAccessResourceFailureException("mongo down"));
        assertThat(persistence.category()).isEqualTo(ErrorCategory.PERSISTENCE_ERROR);
        assertThat(persistence.attempts()).isEqualTo(3);
        assertThat(recoverer.classify(new IllegalStateException("bug")).category())
                .isEqualTo(ErrorCategory.UNEXPECTED_ERROR);
    }

    @Test
    void causeIsTruncatedTo500Characters() {
        var failure = recoverer.classify(new IllegalStateException("x".repeat(2_000)));

        assertThat(failure.cause()).hasSize(500);
    }

    private Map<String, String> headers(ConsumerRecord<byte[], byte[]> record, Exception e) {
        return StreamSupport.stream(recoverer.metadataHeaders(record, e).spliterator(), false)
                .collect(Collectors.toMap(Header::key, h -> new String(h.value(), StandardCharsets.UTF_8)));
    }

    private static ConsumerRecord<byte[], byte[]> record(String value) {
        return new ConsumerRecord<>("orders.created.v1", 0, 42L, "ORD-KEY".getBytes(StandardCharsets.UTF_8),
                value.getBytes(StandardCharsets.UTF_8));
    }
}
