package com.b2b.orders.processor.domain.pricing;

import java.math.BigDecimal;
import java.util.List;

public record OrderTotals(BigDecimal grossSubtotal, BigDecimal discount, BigDecimal netSubtotal, BigDecimal tax, BigDecimal grandTotal) {

    /** Los totales son la suma de los importes ya redondeados de cada línea. */
    public static OrderTotals sumOf(List<PricedLine> lines) {
        BigDecimal gross = Money.ZERO, discount = Money.ZERO, net = Money.ZERO, tax = Money.ZERO, total = Money.ZERO;
        for (PricedLine l : lines) {
            gross = gross.add(l.grossSubtotal());
            discount = discount.add(l.discount());
            net = net.add(l.netSubtotal());
            tax = tax.add(l.taxAmount());
            total = total.add(l.lineTotal());
        }
        return new OrderTotals(gross, discount, net, tax, total);
    }
}
