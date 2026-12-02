package com.b2b.orders.processor.domain.pricing;

import com.b2b.orders.processor.domain.model.TaxCategory;
import java.math.BigDecimal;

public record PricedLine(
        String productId,
        String name,
        String sku,
        TaxCategory taxCategory,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal discountRate,
        BigDecimal taxRate,
        BigDecimal grossSubtotal,
        BigDecimal discount,
        BigDecimal netSubtotal,
        BigDecimal taxAmount,
        BigDecimal lineTotal) {
}
