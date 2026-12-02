package com.b2b.orders.processor.infrastructure.mongo;

import com.b2b.orders.processor.application.model.ProcessingResult;
import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.pricing.OrderTotals;
import com.b2b.orders.processor.domain.pricing.PricedLine;

final class OrderDocumentMapper {

    private OrderDocumentMapper() {
    }

    static OrderDocument toDocument(ProcessingResult r) {
        Order o = r.order();
        return new OrderDocument(
                o.orderId(),
                o.eventVersion(),
                o.eventId(),
                r.status().name(),
                o.market().name(),
                o.currency().name(),
                o.channel(),
                o.clientId(),
                client(r.client()),
                o.items().stream().map(i -> new OrderDocument.ItemDoc(i.productId(), i.quantity(), i.unitPrice())).toList(),
                r.pricing() == null ? null : r.pricing().lines().stream().map(OrderDocumentMapper::line).toList(),
                r.pricing() == null ? null : totals(r.pricing().totals()),
                r.rejection() == null ? null : new OrderDocument.ReasonDoc(r.rejection().code().name(), r.rejection().message()),
                r.failure() == null ? null : new OrderDocument.FailureDoc(r.failure().dependency(), r.failure().kind().name(),
                        r.failure().attempts(), r.failure().message()),
                r.outbound().map(e -> e.eventId()).orElse(null),
                o.occurredAt(),
                r.processedAt());
    }

    private static OrderDocument.ClientSnapshot client(Client c) {
        return c == null ? null : new OrderDocument.ClientSnapshot(c.clientId(), c.name(), c.status().name(),
                c.segment().name(), c.taxRegime().name(), c.market().name());
    }

    private static OrderDocument.LineDoc line(PricedLine l) {
        return new OrderDocument.LineDoc(l.productId(), l.name(), l.sku(), l.taxCategory().name(), l.quantity(),
                l.unitPrice(), l.discountRate(), l.taxRate(), l.grossSubtotal(), l.discount(), l.netSubtotal(),
                l.taxAmount(), l.lineTotal());
    }

    private static OrderDocument.TotalsDoc totals(OrderTotals t) {
        return new OrderDocument.TotalsDoc(t.grossSubtotal(), t.discount(), t.netSubtotal(), t.tax(), t.grandTotal());
    }
}
