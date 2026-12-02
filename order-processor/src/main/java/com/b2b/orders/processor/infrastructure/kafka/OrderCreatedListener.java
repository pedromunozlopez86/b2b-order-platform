package com.b2b.orders.processor.infrastructure.kafka;

import com.b2b.orders.processor.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.processor.domain.validation.UnvalidatedOrder;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;

/**
 * Adaptador de entrada. Solo traduce bytes → caso de uso; los errores los resuelve el error handler
 * (reintento acotado de persistencia o DLT). El offset se confirma por registro al terminar sin excepción.
 */
public final class OrderCreatedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderCreatedListener.class);
    static final String[] MDC_KEYS = {"orderId", "eventId", "eventVersion"};

    private final EventJson json;
    private final ProcessOrderUseCase useCase;

    public OrderCreatedListener(EventJson json, ProcessOrderUseCase useCase) {
        this.json = json;
        this.useCase = useCase;
    }

    @KafkaListener(id = "order-processor", topics = "${processor.topics.input}")
    public void onMessage(ConsumerRecord<byte[], byte[]> record) {
        try {
            UnvalidatedOrder raw = json.readOrderCreated(record.value());
            putIfPresent("orderId", raw.orderId());
            putIfPresent("eventId", raw.eventId());
            putIfPresent("eventVersion", raw.eventVersion() == null ? null : raw.eventVersion().toString());
            log.atInfo().addKeyValue("transition", "ORDER_RECEIVED")
                    .log("ORDER_RECEIVED partition={} offset={}", record.partition(), record.offset());
            useCase.process(raw);
        } finally {
            for (String key : MDC_KEYS) {
                MDC.remove(key);
            }
        }
    }

    private static void putIfPresent(String key, String value) {
        if (value != null) {
            MDC.put(key, value);
        }
    }
}
