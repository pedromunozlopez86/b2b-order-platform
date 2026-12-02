package com.b2b.orders.processor.application.port.out;

import com.b2b.orders.processor.application.error.ExternalDependencyException;
import com.b2b.orders.processor.domain.model.Product;

/** Resultado de consultar un producto: una consulta fallida no invalida las respuestas definitivas de las demás. */
public sealed interface ProductLookup {

    record Found(Product product) implements ProductLookup {
    }

    record NotFound(String productId) implements ProductLookup {
    }

    record Failed(String productId, ExternalDependencyException error) implements ProductLookup {
    }
}
