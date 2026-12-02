package com.b2b.orders.processor.application.error;

import com.b2b.orders.processor.application.model.FailureDetail;

/** El pedido quedó persistido como TECHNICAL_FAILURE; el evento original debe ir a la DLT para un redrive. */
public final class TechnicalFailureException extends ProcessingException {

    public TechnicalFailureException(FailureDetail failure) {
        super(failure.kind() == ExternalDependencyException.Kind.TRANSIENT ? ErrorCategory.EXTERNAL_TRANSIENT
                : ErrorCategory.EXTERNAL_PERMANENT, failure.attempts(), "order-processor/" + failure.dependency(),
                failure.message(), null);
    }
}
