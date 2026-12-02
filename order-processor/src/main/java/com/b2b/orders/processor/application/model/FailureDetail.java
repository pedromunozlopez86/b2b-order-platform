package com.b2b.orders.processor.application.model;

import com.b2b.orders.processor.application.error.ExternalDependencyException;

/** Por qué no se pudo decidir el pedido; queda persistido para el runbook y el redrive. */
public record FailureDetail(String dependency, ExternalDependencyException.Kind kind, int attempts, String message) {

    public static FailureDetail of(ExternalDependencyException e) {
        return new FailureDetail(e.dependency(), e.kind(), e.attempts(), e.getMessage());
    }
}
