package com.b2b.orders.processor.infrastructure.config;

import com.b2b.orders.processor.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.processor.application.port.out.ClientCatalog;
import com.b2b.orders.processor.application.port.out.IdGenerator;
import com.b2b.orders.processor.application.port.out.OrderResultStore;
import com.b2b.orders.processor.application.port.out.OutboxDispatcher;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.application.port.out.ProductCatalog;
import com.b2b.orders.processor.application.service.OrderProcessingService;
import com.b2b.orders.processor.domain.policy.EligibilityPolicy;
import com.b2b.orders.processor.domain.pricing.OrderPricingService;
import com.b2b.orders.processor.domain.validation.OrderValidator;
import java.time.Clock;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ApplicationConfig {

    @Bean
    IdGenerator idGenerator() {
        return () -> UUID.randomUUID().toString();
    }

    @Bean
    ProcessOrderUseCase processOrderUseCase(OrderValidator validator, EligibilityPolicy eligibility,
            OrderPricingService pricing, ClientCatalog clients, ProductCatalog products, OrderResultStore store,
            OutboxDispatcher outbox, ProcessingMetrics metrics, IdGenerator ids, Clock clock) {
        return new OrderProcessingService(validator, eligibility, pricing, clients, products, store, outbox, metrics,
                ids, clock);
    }
}
