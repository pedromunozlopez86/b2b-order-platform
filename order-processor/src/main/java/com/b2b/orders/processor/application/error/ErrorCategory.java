package com.b2b.orders.processor.application.error;

/** Categorías de fallo que terminan en la DLT (contrato: contracts/events/dlt-headers.md). */
public enum ErrorCategory {
    VALIDATION_ERROR,
    EXTERNAL_TRANSIENT,
    EXTERNAL_PERMANENT,
    VERSION_CONFLICT,
    PERSISTENCE_ERROR,
    UNEXPECTED_ERROR
}
