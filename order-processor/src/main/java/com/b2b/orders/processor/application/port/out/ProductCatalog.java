package com.b2b.orders.processor.application.port.out;

import com.b2b.orders.processor.domain.model.Market;
import java.util.List;
import java.util.Map;

public interface ProductCatalog {
    /** Devuelve una entrada por cada productId pedido; nunca lanza por un producto individual. */
    Map<String, ProductLookup> findAll(List<String> productIds, Market market, String correlationId);
}
