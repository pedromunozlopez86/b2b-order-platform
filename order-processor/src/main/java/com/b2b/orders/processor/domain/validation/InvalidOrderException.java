package com.b2b.orders.processor.domain.validation;

import java.util.List;

public final class InvalidOrderException extends RuntimeException {
    private final List<String> violations;

    public InvalidOrderException(List<String> violations) {
        super(String.join("; ", violations));
        this.violations = List.copyOf(violations);
    }

    public List<String> violations() {
        return violations;
    }
}
