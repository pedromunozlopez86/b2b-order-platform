package com.b2b.orders.processor.domain.model;

import java.util.Objects;

/** Producto tal como existe en un mercado concreto (el estado depende del mercado). */
public record Product(String productId, String name, String sku, ProductStatus status, TaxCategory taxCategory) {
    public Product {
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(taxCategory, "taxCategory");
    }
}
