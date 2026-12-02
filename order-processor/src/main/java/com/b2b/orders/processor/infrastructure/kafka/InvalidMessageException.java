package com.b2b.orders.processor.infrastructure.kafka;

/** El mensaje no es JSON válido para el contrato. El mensaje de la excepción nunca incluye el payload. */
public final class InvalidMessageException extends RuntimeException {

    public InvalidMessageException(String sanitizedMessage) {
        super(sanitizedMessage);
    }
}
