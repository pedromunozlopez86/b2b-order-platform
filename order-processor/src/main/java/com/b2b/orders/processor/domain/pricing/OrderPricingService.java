package com.b2b.orders.processor.domain.pricing;

import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.OrderItem;
import com.b2b.orders.processor.domain.model.Product;
import com.b2b.orders.processor.domain.policy.DiscountPolicy;
import com.b2b.orders.processor.domain.policy.TaxPolicy;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Aplica el orden de cálculo del enunciado; cada importe se redondea a 2 decimales HALF_UP. */
public final class OrderPricingService {
    private final TaxPolicy taxPolicy;
    private final DiscountPolicy discountPolicy;

    public OrderPricingService(TaxPolicy taxPolicy, DiscountPolicy discountPolicy) {
        this.taxPolicy = Objects.requireNonNull(taxPolicy);
        this.discountPolicy = Objects.requireNonNull(discountPolicy);
    }

    public PricedOrder price(Order order, Client client, Map<String, Product> products) {
        List<PricedLine> lines = order.items().stream()
                .map(item -> priceLine(order, client, item, Objects.requireNonNull(products.get(item.productId()), item.productId())))
                .toList();
        return new PricedOrder(lines, OrderTotals.sumOf(lines));
    }

    private PricedLine priceLine(Order order, Client client, OrderItem item, Product product) {
        BigDecimal discountRate = discountPolicy.rateFor(client.segment(), item.quantity());
        BigDecimal taxRate = taxPolicy.rateFor(order.market(), product.taxCategory(), client.taxRegime());

        BigDecimal gross = Money.round(item.unitPrice().multiply(BigDecimal.valueOf(item.quantity())));
        BigDecimal discount = Money.round(gross.multiply(discountRate));
        BigDecimal net = Money.round(gross.subtract(discount));
        BigDecimal tax = Money.round(net.multiply(taxRate));
        BigDecimal total = Money.round(net.add(tax));

        return new PricedLine(product.productId(), product.name(), product.sku(), product.taxCategory(), item.quantity(),
                item.unitPrice(), discountRate, taxRate, gross, discount, net, tax, total);
    }
}
