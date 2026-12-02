package com.b2b.orders.processor.it;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

import com.b2b.orders.processor.application.model.ProcessingOutcome;
import com.b2b.orders.processor.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.processor.infrastructure.kafka.EventJson;
import com.b2b.orders.processor.infrastructure.mongo.InboxDocument;
import com.b2b.orders.processor.infrastructure.mongo.OrderDocument;
import com.b2b.orders.processor.infrastructure.mongo.OutboxDocument;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

class OrderProcessingIT extends IntegrationTestSupport {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MongoTemplate mongo;

    @Autowired
    ProcessOrderUseCase useCase;

    @Autowired
    EventJson eventJson;

    @Test
    void statementExampleIsApprovedPersistedAndPublishedAccordingToTheContract() throws Exception {
        String orderId = id("ORD");
        String eventId = id("EVT");
        send(orderId, orderCreated(eventId, 1, orderId, "CLI-99821"));

        JsonNode event = value(PROBE.awaitRecords(OUTPUT, orderId, 1, TIMEOUT).getFirst());

        assertMatchesSchema(event);
        assertThat(event.get("status").asText()).isEqualTo("APPROVED");
        assertThat(event.get("sourceEventId").asText()).isEqualTo(eventId);
        assertThat(event.get("totals").get("grandTotal").decimalValue()).isEqualByComparingTo("2100.11");
        OrderDocument stored = mongo.findById(orderId, OrderDocument.class);
        assertThat(stored.status()).isEqualTo("APPROVED");
        assertThat(stored.totals().grandTotal()).isEqualByComparingTo("2100.11");
        assertThat(stored.outboundEventId()).isEqualTo(event.get("eventId").asText());
        assertThat(outbox(orderId)).singleElement()
                .satisfies(o -> assertThat(o.status()).isEqualTo(OutboxDocument.PUBLISHED));
    }

    @Test
    void blockedClientIsRejectedWithoutAskingForProducts() throws Exception {
        String orderId = id("ORD");
        int productCallsBefore = PRODUCTS.findAll(getRequestedFor(urlPathMatching("/products/.*"))).size();
        send(orderId, orderCreated(id("EVT"), 1, orderId, "CLI-BLOCKED"));

        JsonNode event = value(PROBE.awaitRecords(OUTPUT, orderId, 1, TIMEOUT).getFirst());

        assertMatchesSchema(event);
        assertThat(event.get("status").asText()).isEqualTo("REJECTED");
        assertThat(event.get("totals").isNull()).isTrue();
        assertThat(event.get("reason").get("code").asText()).isEqualTo("CLIENT_BLOCKED");
        assertThat(PRODUCTS.findAll(getRequestedFor(urlPathMatching("/products/.*")))).hasSize(productCallsBefore);
    }

    @Test
    void redeliveredEventIdHasASingleEffect() {
        String orderId = id("ORD");
        String event = orderCreated(id("EVT"), 1, orderId, "CLI-99821");
        send(orderId, event);
        PROBE.awaitRecords(OUTPUT, orderId, 1, TIMEOUT);

        send(orderId, event);

        assertThat(PROBE.settle(OUTPUT, orderId, Duration.ofSeconds(3))).hasSize(1);
        assertThat(PROBE.settle(DLT, orderId, Duration.ZERO)).isEmpty();
        assertThat(outbox(orderId)).hasSize(1);
    }

    @Test
    void sameVersionWithAnotherEventIdIsAVersionConflictInTheDlt() {
        String orderId = id("ORD");
        String first = id("EVT");
        String second = id("EVT");
        send(orderId, orderCreated(first, 2, orderId, "CLI-99821"));
        PROBE.awaitRecords(OUTPUT, orderId, 1, TIMEOUT);

        send(orderId, orderCreated(second, 2, orderId, "CLI-99821"));

        Map<String, String> headers = headers(PROBE.awaitRecords(DLT, orderId, 1, TIMEOUT).getFirst());
        assertThat(headers).containsEntry("x-error-category", "VERSION_CONFLICT")
                .containsEntry("x-event-id", second).containsEntry("x-event-version", "2");
        assertThat(mongo.findById(orderId, OrderDocument.class).sourceEventId()).isEqualTo(first);
        assertThat(PROBE.settle(OUTPUT, orderId, Duration.ZERO)).hasSize(1);
    }

    @Test
    void olderVersionArrivingLateIsIgnored() {
        String orderId = id("ORD");
        send(orderId, orderCreated(id("EVT"), 5, orderId, "CLI-99821"));
        PROBE.awaitRecords(OUTPUT, orderId, 1, TIMEOUT);

        send(orderId, orderCreated(id("EVT"), 4, orderId, "CLI-99821"));

        assertThat(PROBE.settle(OUTPUT, orderId, Duration.ofSeconds(3))).hasSize(1);
        assertThat(PROBE.settle(DLT, orderId, Duration.ZERO)).isEmpty();
        assertThat(mongo.findById(orderId, OrderDocument.class).eventVersion()).isEqualTo(5);
    }

    @Test
    void concurrentDeliveriesOfTheSameEventProduceExactlyOneEffect() throws Exception {
        String orderId = id("ORD");
        String eventId = id("EVT");
        byte[] raw = orderCreated(eventId, 1, orderId, "CLI-99821").getBytes(StandardCharsets.UTF_8);

        List<ProcessingOutcome> outcomes = concurrently(16, i -> useCase.process(eventJson.readOrderCreated(raw)));

        assertThat(outcomes).filteredOn(o -> o.type() == ProcessingOutcome.Type.PROCESSED).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o.type() == ProcessingOutcome.Type.DUPLICATE).hasSize(15);
        assertThat(mongo.count(Query.query(where("_id").is(orderId)), OrderDocument.class)).isEqualTo(1);
        assertThat(mongo.count(Query.query(where("orderId").is(orderId)), InboxDocument.class)).isEqualTo(1);
        assertThat(outbox(orderId)).hasSize(1);
        assertThat(PROBE.settle(OUTPUT, orderId, Duration.ofSeconds(2))).hasSize(1);
    }

    @Test
    void concurrentVersionsConvergeOnTheHighestOne() throws Exception {
        String orderId = id("ORD");
        int versions = 8;

        List<ProcessingOutcome> outcomes = concurrently(versions, i -> useCase.process(eventJson.readOrderCreated(
                orderCreated(id("EVT"), i + 1, orderId, "CLI-99821").getBytes(StandardCharsets.UTF_8))));

        long applied = outcomes.stream().filter(o -> o.type() == ProcessingOutcome.Type.PROCESSED).count();
        assertThat(outcomes).allMatch(o -> o.type() != ProcessingOutcome.Type.DUPLICATE);
        assertThat(mongo.findById(orderId, OrderDocument.class).eventVersion()).isEqualTo(versions);
        assertThat(outbox(orderId)).hasSize((int) applied);
    }

    @Test
    void exhaustedTransientFailureIsRecordedAndDeadLetteredWithTheOriginalBytesThenRedriven() throws Exception {
        String orderId = id("ORD");
        String eventId = id("EVT");
        String clientId = "CLI-DOWN-" + UUID.randomUUID();
        stubClientFailing(clientId, 503);
        byte[] original = orderCreated(eventId, 1, orderId, clientId).getBytes(StandardCharsets.UTF_8);
        send(orderId, original);

        ConsumerRecord<byte[], byte[]> dead = PROBE.awaitRecords(DLT, orderId, 1, TIMEOUT).getFirst();

        assertThat(dead.value()).isEqualTo(original);
        assertThat(new String(dead.key(), StandardCharsets.UTF_8)).isEqualTo(orderId);
        assertThat(headers(dead)).containsEntry("x-error-category", "EXTERNAL_TRANSIENT")
                .containsEntry("x-attempts", "3")
                .containsEntry("x-component", "order-processor/clients-api")
                .containsEntry("x-order-id", orderId)
                .containsEntry("x-event-id", eventId)
                .containsEntry("kafka_dlt-original-topic", INPUT)
                .containsKeys("x-error-cause", "x-failed-at", "kafka_dlt-original-offset")
                .doesNotContainKey("kafka_dlt-exception-stacktrace");
        assertThat(mongo.findById(orderId, OrderDocument.class).status()).isEqualTo("TECHNICAL_FAILURE");
        assertThat(PROBE.settle(OUTPUT, orderId, Duration.ZERO)).isEmpty();

        // Redrive: la dependencia se recuperó y se reinyectan los mismos bytes desde la DLT.
        stubClient(clientId, "ACTIVE");
        send(orderId, dead.value());

        assertThat(value(PROBE.awaitRecords(OUTPUT, orderId, 1, TIMEOUT).getFirst()).get("status").asText())
                .isEqualTo("APPROVED");
        assertThat(mongo.findById(orderId, OrderDocument.class).status()).isEqualTo("APPROVED");
    }

    @Test
    void malformedMessageGoesToTheDltUntouched() {
        String orderId = id("ORD");
        byte[] garbage = "{\"orderId\":\"x\", not json".getBytes(StandardCharsets.UTF_8);
        send(orderId, garbage);

        ConsumerRecord<byte[], byte[]> dead = PROBE.awaitRecords(DLT, orderId, 1, TIMEOUT).getFirst();

        assertThat(dead.value()).isEqualTo(garbage);
        assertThat(headers(dead)).containsEntry("x-error-category", "VALIDATION_ERROR")
                .containsEntry("x-attempts", "1")
                .containsEntry("x-order-id", orderId);
    }

    @Test
    void invalidOrderIsAValidationErrorWithItsIdentifiers() {
        String orderId = id("ORD");
        String eventId = id("EVT");
        send(orderId, """
                {"eventId":"%s","eventVersion":1,"occurredAt":"2026-09-18T15:42:10Z","orderId":"%s","market":"MX",\
                "currency":"MXN","clientId":"CLI-99821","channel":"C1","items":[]}""".formatted(eventId, orderId));

        Map<String, String> headers = headers(PROBE.awaitRecords(DLT, orderId, 1, TIMEOUT).getFirst());

        assertThat(headers).containsEntry("x-error-category", "VALIDATION_ERROR").containsEntry("x-event-id", eventId);
        assertThat(mongo.findById(orderId, OrderDocument.class)).isNull();
    }

    @Test
    void relayPublishesWhatWasCommittedButNeverSent() {
        // Simula un crash entre el commit y el envío: el evento queda PENDING en el outbox.
        String orderId = id("ORD");
        String outboundId = id("OUT");
        String payload = """
                {"eventId":"%s","eventVersion":1,"occurredAt":"2026-09-18T15:42:11Z","sourceEventId":"E",\
                "orderId":"%s","status":"REJECTED","market":"MX","currency":"MXN","totals":null,\
                "reason":{"code":"CLIENT_BLOCKED","message":"blocked"}}""".formatted(outboundId, orderId);
        mongo.insert(OutboxDocument.pending(outboundId, orderId, OUTPUT, payload, Instant.now()));

        ConsumerRecord<byte[], byte[]> published = PROBE.awaitRecords(OUTPUT, orderId, 1, TIMEOUT).getFirst();

        assertThat(new String(published.value(), StandardCharsets.UTF_8)).isEqualTo(payload);
        assertThat(mongo.findById(outboundId, OutboxDocument.class).status()).isEqualTo(OutboxDocument.PUBLISHED);
    }

    // ---------------------------------------------------------------------------------------------------------

    private List<OutboxDocument> outbox(String orderId) {
        return mongo.find(Query.query(where("aggregateId").is(orderId)), OutboxDocument.class);
    }

    private static <T> List<T> concurrently(int n, ThrowingFunction<T> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.apply(index);
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        }
    }

    @FunctionalInterface
    private interface ThrowingFunction<T> {
        T apply(int index) throws Exception;
    }

    private static String id(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private static JsonNode value(ConsumerRecord<byte[], byte[]> record) throws Exception {
        return JSON.readTree(record.value());
    }

    private static Map<String, String> headers(ConsumerRecord<byte[], byte[]> record) {
        Map<String, String> headers = new HashMap<>();
        for (Header h : record.headers()) {
            headers.put(h.key(), new String(h.value(), StandardCharsets.UTF_8));
        }
        return headers;
    }

    private static void assertMatchesSchema(JsonNode event) throws Exception {
        JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(
                Files.readString(Path.of("..", "contracts", "events", "orders.processed.v1.schema.json")),
                SchemaValidatorsConfig.builder().formatAssertionsEnabled(true).build());
        assertThat(schema.validate(event)).isEmpty();
    }
}
