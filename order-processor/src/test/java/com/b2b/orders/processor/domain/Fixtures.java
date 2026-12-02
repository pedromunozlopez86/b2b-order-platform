package com.b2b.orders.processor.domain;

import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.ClientStatus;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.OrderItem;
import com.b2b.orders.processor.domain.model.Product;
import com.b2b.orders.processor.domain.model.ProductStatus;
import com.b2b.orders.processor.domain.model.Segment;
import com.b2b.orders.processor.domain.model.TaxCategory;
import com.b2b.orders.processor.domain.model.TaxRegime;
import java.math.BigDecimal;
import java.util.List;

public final class Fixtures {
    private Fixtures() {
    }

    public static Client client(Segment segment, TaxRegime regime, Market market) {
        return new Client("CLI-1", "Cliente", ClientStatus.ACTIVE, segment, regime, market);
    }

    public static Product product(String id, TaxCategory category) {
        return new Product(id, "Producto " + id, "SKU-" + id, ProductStatus.ACTIVE, category);
    }

    public static OrderItem item(String productId, int quantity, String unitPrice) {
        return new OrderItem(productId, quantity, new BigDecimal(unitPrice));
    }

    public static Order order(Market market, OrderItem... items) {
        return new Order("EVT-1", 1, null, "ORD-1", market, market.currency(), "CLI-1", "C1", List.of(items));
    }

    /** Evento de ejemplo del enunciado (sección 5). */
    public static Order statementExample() {
        return order(Market.MX, item("PRD-001", 24, "35.5"), item("PRD-008", 12, "82.0"));
    }
}
