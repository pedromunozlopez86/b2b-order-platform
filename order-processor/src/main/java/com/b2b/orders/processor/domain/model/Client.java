package com.b2b.orders.processor.domain.model;

import java.util.Objects;

public record Client(String clientId, String name, ClientStatus status, Segment segment, TaxRegime taxRegime, Market market) {
    public Client {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(segment, "segment");
        Objects.requireNonNull(taxRegime, "taxRegime");
        Objects.requireNonNull(market, "market");
    }
}
