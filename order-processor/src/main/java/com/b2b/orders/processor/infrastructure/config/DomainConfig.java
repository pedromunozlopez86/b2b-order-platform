package com.b2b.orders.processor.infrastructure.config;

import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.domain.policy.DiscountPolicy;
import com.b2b.orders.processor.domain.policy.EligibilityPolicy;
import com.b2b.orders.processor.domain.policy.TaxPolicy;
import com.b2b.orders.processor.domain.pricing.OrderPricingService;
import com.b2b.orders.processor.domain.validation.OrderValidator;
import com.b2b.orders.processor.infrastructure.metrics.MicrometerProcessingMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** El dominio no tiene anotaciones: se cablea aquí con @Bean. */
@Configuration(proxyBeanMethods = false)
public class DomainConfig {

    @Bean
    OrderValidator orderValidator() {
        return new OrderValidator();
    }

    @Bean
    EligibilityPolicy eligibilityPolicy() {
        return new EligibilityPolicy();
    }

    @Bean
    OrderPricingService orderPricingService() {
        return new OrderPricingService(new TaxPolicy(), new DiscountPolicy());
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ProcessingMetrics processingMetrics(MeterRegistry registry) {
        return new MicrometerProcessingMetrics(registry);
    }
}
