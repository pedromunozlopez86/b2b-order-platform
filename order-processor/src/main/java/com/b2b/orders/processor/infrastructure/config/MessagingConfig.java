package com.b2b.orders.processor.infrastructure.config;

import com.b2b.orders.processor.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.infrastructure.kafka.DeadLetterRecoverer;
import com.b2b.orders.processor.infrastructure.kafka.EventJson;
import com.b2b.orders.processor.infrastructure.kafka.OrderCreatedListener;
import com.b2b.orders.processor.infrastructure.outbox.OutboxPublisher;
import com.b2b.orders.processor.infrastructure.outbox.OutboxRelayScheduler;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class MessagingConfig {

    /** Reintentos locales solo para fallos transitorios de MongoDB; HTTP ya se reintentó en su adaptador. */
    static final int PERSISTENCE_RETRIES = 2;

    @Bean
    EventJson eventJson() {
        return new EventJson();
    }

    @Bean
    OrderCreatedListener orderCreatedListener(EventJson json, ProcessOrderUseCase useCase) {
        return new OrderCreatedListener(json, useCase);
    }

    /** Boot lo asocia automáticamente al listener container factory. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<byte[], byte[]> kafka, EventJson json,
            ProcessingMetrics metrics, Clock clock, ProcessorProperties props) {
        DeadLetterRecoverer recoverer = new DeadLetterRecoverer(kafka, props.topics().deadLetter(), json, metrics, clock,
                PERSISTENCE_RETRIES + 1);
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(PERSISTENCE_RETRIES);
        backOff.setInitialInterval(1_000);
        backOff.setMultiplier(2.0);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        // Lista blanca: todo lo demás (validación, conflicto, fallo externo ya reintentado, bug) va directo a la DLT.
        handler.defaultFalse();
        handler.addRetryableExceptions(TransientDataAccessException.class, DataAccessResourceFailureException.class);
        return handler;
    }

    @Bean
    OutboxPublisher outboxPublisher(MongoTemplate mongo, KafkaTemplate<byte[], byte[]> kafka, Clock clock,
            ProcessorProperties props, MeterRegistry registry) {
        ProcessorProperties.Outbox cfg = props.outbox();
        OutboxPublisher publisher = new OutboxPublisher(mongo, kafka, clock, cfg.lease(), cfg.publishTimeout(),
                cfg.batchSize());
        Gauge.builder("outbox.pending", publisher, OutboxPublisher::pendingCount)
                .description("Eventos del outbox aún no publicados en Kafka").register(registry);
        Gauge.builder("outbox.oldest.pending.seconds", publisher, OutboxPublisher::oldestPendingSeconds)
                .description("Antigüedad del evento pendiente más viejo").baseUnit("seconds").register(registry);
        return publisher;
    }

    @Bean
    OutboxRelayScheduler outboxRelayScheduler(OutboxPublisher publisher) {
        return new OutboxRelayScheduler(publisher);
    }
}
