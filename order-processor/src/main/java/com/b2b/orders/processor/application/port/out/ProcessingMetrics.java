package com.b2b.orders.processor.application.port.out;

import com.b2b.orders.processor.application.error.ErrorCategory;
import com.b2b.orders.processor.domain.model.OrderStatus;
import java.time.Duration;

public interface ProcessingMetrics {

    void processed(OrderStatus status, Duration elapsed);

    void duplicate(DuplicateType type);

    void deadLettered(ErrorCategory category);

    void externalRetry(String dependency);

    enum DuplicateType { EVENT_ID, STALE }
}
