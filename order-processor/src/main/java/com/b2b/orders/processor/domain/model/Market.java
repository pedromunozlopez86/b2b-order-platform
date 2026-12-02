package com.b2b.orders.processor.domain.model;

import java.util.Optional;

public enum Market {
    MX(Currency.MXN),
    CO(Currency.COP),
    PE(Currency.PEN);

    private final Currency currency;

    Market(Currency currency) {
        this.currency = currency;
    }

    public Currency currency() {
        return currency;
    }

    public static Optional<Market> parse(String raw) {
        for (Market m : values()) {
            if (m.name().equals(raw)) {
                return Optional.of(m);
            }
        }
        return Optional.empty();
    }
}
