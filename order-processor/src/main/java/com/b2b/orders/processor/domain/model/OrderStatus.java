package com.b2b.orders.processor.domain.model;

/** APPROVED y REJECTED son decisiones de negocio; TECHNICAL_FAILURE indica que no se pudo decidir. */
public enum OrderStatus {
    APPROVED,
    REJECTED,
    TECHNICAL_FAILURE;

    public boolean isBusinessDecision() {
        return this != TECHNICAL_FAILURE;
    }
}
