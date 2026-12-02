package com.b2b.orders.processor.infrastructure.kafka;

import com.b2b.orders.processor.application.model.OrderProcessedEvent;
import com.b2b.orders.processor.domain.validation.UnvalidatedOrder;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.util.Optional;

/**
 * JSON de los eventos, con un ObjectMapper propio (no el de Spring MVC):
 * - entrada estricta en tipos (2.5 no se trunca a 2, "3" no se convierte en 3) y tolerante a campos nuevos;
 * - salida con BigDecimal sin notación científica e instantes ISO-8601.
 */
public final class EventJson {

    private final ObjectMapper mapper = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    public UnvalidatedOrder readOrderCreated(byte[] value) {
        if (value == null || value.length == 0) {
            throw new InvalidMessageException("empty message value");
        }
        try {
            OrderCreatedMessage message = mapper.readValue(value, OrderCreatedMessage.class);
            if (message == null) {
                throw new InvalidMessageException("message value is JSON null");
            }
            return message.toUnvalidated();
        } catch (JsonProcessingException e) {
            throw new InvalidMessageException(describe(e));
        } catch (IOException e) {
            throw new InvalidMessageException("unreadable message value: " + e.getClass().getSimpleName());
        }
    }

    public String writeOrderProcessed(OrderProcessedEvent event) {
        try {
            return mapper.writeValueAsString(OrderProcessedMessage.from(event));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialize outbound event " + event.eventId(), e);
        }
    }

    /** Lectura laxa de identificadores para los headers de la DLT (el mensaje puede ser inválido). */
    public Optional<JsonNode> tryReadTree(byte[] value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            JsonNode node = mapper.readTree(value);
            return node != null && node.isObject() ? Optional.of(node) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Ubicación y tipo del error, sin el texto del payload (puede contener datos sensibles). */
    private static String describe(JsonProcessingException e) {
        JsonLocation at = e.getLocation();
        String where = at == null ? "" : " at line " + at.getLineNr() + ", column " + at.getColumnNr();
        String path = "";
        if (e instanceof JsonMappingException m && !m.getPath().isEmpty()) {
            StringBuilder sb = new StringBuilder("$");
            for (JsonMappingException.Reference ref : m.getPath()) {
                sb.append(ref.getFieldName() != null ? "." + ref.getFieldName() : "[" + ref.getIndex() + "]");
            }
            path = " (field " + sb + ")";
        }
        return "malformed JSON: " + e.getClass().getSimpleName() + where + path;
    }
}
