package com.b2b.orders.processor.it;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Infraestructura real compartida por todos los IT (singleton containers): Kafka KRaft, MongoDB como replica set
 * (transacciones reales) y WireMock en lugar de products-api y clients-api.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class IntegrationTestSupport {

    static final String INPUT = "orders.created.v1";
    static final String OUTPUT = "orders.processed.v1";
    static final String DLT = "orders.processing.dlt";

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7.0");
    static final WireMockServer CLIENTS = new WireMockServer(wireMockConfig().dynamicPort());
    static final WireMockServer PRODUCTS = new WireMockServer(wireMockConfig().dynamicPort());
    static final KafkaProbe PROBE;
    static final KafkaProducer<byte[], byte[]> PRODUCER;

    static {
        KAFKA.start();
        MONGO.start();
        CLIENTS.start();
        PRODUCTS.start();
        try (AdminClient admin = AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(INPUT, 3, (short) 1), new NewTopic(OUTPUT, 3, (short) 1),
                    new NewTopic(DLT, 3, (short) 1))).all().get();
        } catch (Exception e) {
            throw new IllegalStateException("cannot create topics", e);
        }
        PRODUCER = new KafkaProducer<>(Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.ACKS_CONFIG, "all"), new ByteArraySerializer(), new ByteArraySerializer());
        PROBE = new KafkaProbe(KAFKA.getBootstrapServers(), List.of(OUTPUT, DLT));
        stubCatalogs();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.data.mongodb.uri", () -> MONGO.getReplicaSetUrl("orders"));
        registry.add("processor.clients.base-url", CLIENTS::baseUrl);
        registry.add("processor.products.base-url", PRODUCTS::baseUrl);
        registry.add("processor.retry.initial-backoff", () -> "10ms");
        registry.add("processor.retry.max-backoff", () -> "20ms");
        registry.add("processor.outbox.relay-interval", () -> "500ms");
        registry.add("processor.outbox.lease", () -> "2s");
    }

    static void send(String key, String value) {
        send(key, value.getBytes(StandardCharsets.UTF_8));
    }

    static void send(String key, byte[] value) {
        try {
            PRODUCER.send(new ProducerRecord<>(INPUT, key.getBytes(StandardCharsets.UTF_8), value)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String orderCreated(String eventId, long version, String orderId, String clientId) {
        return """
                {"eventId":"%s","eventVersion":%d,"occurredAt":"2026-09-18T15:42:10Z","orderId":"%s","market":"MX",\
                "currency":"MXN","clientId":"%s","channel":"C1","items":[{"productId":"PRD-001","quantity":24,\
                "unitPrice":35.5},{"productId":"PRD-008","quantity":12,"unitPrice":82.0}]}"""
                .formatted(eventId, version, orderId, clientId);
    }

    static void stubClient(String clientId, String status) {
        CLIENTS.stubFor(get(urlPathEqualTo("/clients/" + clientId)).willReturn(okJson("""
                {"clientId":"%s","name":"Distribuidora","status":"%s","segment":"WHOLESALE","taxRegime":"GENERAL",\
                "market":"MX","creditLimit":100000}""".formatted(clientId, status))));
    }

    static void stubClientFailing(String clientId, int httpStatus) {
        CLIENTS.stubFor(get(urlPathEqualTo("/clients/" + clientId)).willReturn(aResponse().withStatus(httpStatus)));
    }

    private static void stubCatalogs() {
        stubClient("CLI-99821", "ACTIVE");
        stubClient("CLI-BLOCKED", "BLOCKED");
        for (String id : List.of("PRD-001", "PRD-008")) {
            PRODUCTS.stubFor(get(urlPathEqualTo("/products/" + id)).willReturn(okJson("""
                    {"productId":"%s","name":"Producto %s","sku":"SKU-%s","status":"ACTIVE","taxCategory":"STANDARD"}"""
                    .formatted(id, id, id))));
        }
    }
}
