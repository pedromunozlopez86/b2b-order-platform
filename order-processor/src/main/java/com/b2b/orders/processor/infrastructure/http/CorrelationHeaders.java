package com.b2b.orders.processor.infrastructure.http;

final class CorrelationHeaders {

    /** Las APIs lo registran en su access log; el order-processor envía el eventId. */
    static final String CORRELATION_ID = "X-Correlation-Id";

    private CorrelationHeaders() {
    }
}
