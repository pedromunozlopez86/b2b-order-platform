package com.b2b.orders.processor.infrastructure.http;

import com.b2b.orders.processor.application.error.ErrorCategory;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.domain.model.OrderStatus;
import com.b2b.orders.processor.infrastructure.config.ProcessorProperties;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.MDC;

final class HttpTestSupport {

    static final ProcessorProperties.Retry RETRY = new ProcessorProperties.Retry(3, Duration.ofMillis(200), 2.0,
            Duration.ofSeconds(2), 0.2, Duration.ofSeconds(2));

    private HttpTestSupport() {
    }

    static ProcessorProperties.Endpoint endpoint(String baseUrl, Duration readTimeout) {
        return new ProcessorProperties.Endpoint(baseUrl, Duration.ofSeconds(1), readTimeout, 4);
    }

    /** Registra los backoffs sin dormir, para que los tests sean rápidos y deterministas. */
    static final class RecordingSleeper implements RetryingExecutor.Sleeper {
        final List<Duration> sleeps = new CopyOnWriteArrayList<>();

        @Override
        public void sleep(Duration duration) {
            sleeps.add(duration);
        }
    }

    /** Captura el orderId del MDC en el hilo que reintenta: prueba que el MDC llega a los virtual threads. */
    static final class RecordingMetrics implements ProcessingMetrics {
        final List<String> retries = new CopyOnWriteArrayList<>();
        final List<String> mdcOrderIds = new CopyOnWriteArrayList<>();

        @Override
        public void processed(OrderStatus status, Duration elapsed) {
        }

        @Override
        public void duplicate(DuplicateType type) {
        }

        @Override
        public void deadLettered(ErrorCategory category) {
        }

        @Override
        public void externalRetry(String dependency) {
            retries.add(dependency);
            mdcOrderIds.add(String.valueOf(MDC.get("orderId")));
        }
    }
}
