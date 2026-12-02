package com.b2b.orders.processor.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.processor.application.model.OrderProcessedEvent;
import com.b2b.orders.processor.domain.model.Currency;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.OrderStatus;
import com.b2b.orders.processor.domain.model.Rejection;
import com.b2b.orders.processor.domain.model.RejectionCode;
import com.b2b.orders.processor.domain.pricing.OrderTotals;
import com.b2b.orders.processor.domain.validation.UnvalidatedOrder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class EventJsonTest {

    private static final Path CONTRACTS = Path.of("..", "contracts", "events");

    private final EventJson json = new EventJson();

    @Test
    void readsTheStatementExampleWithExactDecimals() {
        UnvalidatedOrder order = json.readOrderCreated(bytes("""
                {"eventId":"01HX7Q","eventVersion":3,"occurredAt":"2026-05-01T12:00:00Z","orderId":"ORD-1",
                 "market":"MX","currency":"MXN","clientId":"CLI-99821","channel":"WEB",
                 "items":[{"productId":"PRD-001","quantity":24,"unitPrice":35.50}],
                 "someFutureField":{"x":1}}
                """));

        assertThat(order.eventVersion()).isEqualTo(3L);
        assertThat(order.items()).singleElement().satisfies(i -> {
            assertThat(i.quantity()).isEqualTo(24);
            assertThat(i.unitPrice()).isEqualByComparingTo("35.50");
        });
    }

    @Test
    void rejectsTypeCoercionsInsteadOfSilentlyFixingThem() {
        assertThatThrownBy(() -> json.readOrderCreated(bytes("""
                {"eventId":"E","items":[{"productId":"P","quantity":2.5,"unitPrice":1}]}""")))
                .isInstanceOf(InvalidMessageException.class)
                .hasMessageContaining("$.items[0].quantity");
        assertThatThrownBy(() -> json.readOrderCreated(bytes("""
                {"eventId":"E","eventVersion":"3"}""")))
                .isInstanceOf(InvalidMessageException.class)
                .hasMessageContaining("$.eventVersion");
    }

    @Test
    void invalidMessagesNeverEchoThePayload() {
        for (String raw : new String[] {"", "null", "not-json SECRET-TOKEN", "{\"eventId\":\"SECRET-TOKEN\"} trailing"}) {
            assertThatThrownBy(() -> json.readOrderCreated(bytes(raw)))
                    .as(raw)
                    .isInstanceOf(InvalidMessageException.class)
                    .hasNoCause()
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRET-TOKEN"));
        }
    }

    @Test
    void approvedEventMatchesTheContractWithPlainDecimals() throws IOException {
        OrderProcessedEvent event = new OrderProcessedEvent("OUT-1", 3, Instant.parse("2026-05-01T12:00:01Z"), "01HX7Q",
                "ORD-1", OrderStatus.APPROVED, Market.MX, Currency.MXN,
                new OrderTotals(new BigDecimal("1E+2"), new BigDecimal("0.00"), new BigDecimal("100.00"),
                        new BigDecimal("16.00"), new BigDecimal("116.00")),
                null);

        String payload = json.writeOrderProcessed(event);
        JsonNode written = assertValid(payload);

        assertThat(payload).contains("\"grossSubtotal\":100,").contains("\"grandTotal\":116.00");
        assertThat(written.get("occurredAt").asText()).isEqualTo("2026-05-01T12:00:01Z");
        assertThat(written.has("reason")).isTrue();
        assertThat(written.get("reason").isNull()).isTrue();
    }

    @Test
    void rejectedEventMatchesTheContractWithExplicitNullTotals() throws IOException {
        OrderProcessedEvent event = new OrderProcessedEvent("OUT-2", 1, Instant.parse("2026-05-01T12:00:01Z"), "E-2",
                "ORD-2", OrderStatus.REJECTED, Market.PE, Currency.PEN, null,
                new Rejection(RejectionCode.CLIENT_BLOCKED, "client CLI-1 is BLOCKED"));

        JsonNode written = assertValid(json.writeOrderProcessed(event));

        assertThat(written.get("totals").isNull()).isTrue();
        assertThat(written.get("reason").get("code").asText()).isEqualTo("CLIENT_BLOCKED");
    }

    private static JsonNode assertValid(String payload) throws IOException {
        SchemaValidatorsConfig config = SchemaValidatorsConfig.builder().formatAssertionsEnabled(true).build();
        JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(
                Files.readString(CONTRACTS.resolve("orders.processed.v1.schema.json")), config);
        JsonNode node = new ObjectMapper().readTree(payload);
        assertThat(schema.validate(node)).as(payload).isEmpty();
        return node;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
