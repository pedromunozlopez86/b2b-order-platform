package com.b2b.orders.processor.domain.policy;

import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.ClientStatus;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.OrderItem;
import com.b2b.orders.processor.domain.model.Product;
import com.b2b.orders.processor.domain.model.ProductStatus;
import com.b2b.orders.processor.domain.model.Rejection;
import com.b2b.orders.processor.domain.model.RejectionCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Reglas de elegibilidad. Devuelve una razón explícita y trazable, o vacío si el pedido es elegible. */
public final class EligibilityPolicy {

    public Optional<Rejection> checkClient(Order order, Optional<Client> maybeClient) {
        if (maybeClient.isEmpty()) {
            return reject(RejectionCode.CLIENT_NOT_FOUND, "client %s does not exist", order.clientId());
        }
        Client client = maybeClient.get();
        if (client.status() != ClientStatus.ACTIVE) {
            return reject(RejectionCode.CLIENT_BLOCKED, "client %s is %s", client.clientId(), client.status());
        }
        if (client.market() != order.market()) {
            return reject(RejectionCode.CLIENT_MARKET_MISMATCH, "client %s belongs to market %s, order market is %s",
                    client.clientId(), client.market(), order.market());
        }
        return Optional.empty();
    }

    /**
     * Evalúa solo los productos cuya consulta tuvo respuesta definitiva (Optional vacío = no existe).
     * Los productos sin respuesta no aparecen en el mapa: un rechazo definitivo no depende de ellos.
     * El código es el del primer producto no elegible en el orden del pedido; el mensaje los lista todos.
     */
    public Optional<Rejection> checkProducts(Order order, Map<String, Optional<Product>> resolved) {
        RejectionCode first = null;
        List<String> problems = new ArrayList<>();
        for (OrderItem item : order.items()) {
            Optional<Product> product = resolved.get(item.productId());
            if (product == null) {
                continue;
            }
            RejectionCode code = null;
            if (product.isEmpty()) {
                code = RejectionCode.PRODUCT_NOT_FOUND;
                problems.add(item.productId() + " not found in " + order.market());
            } else if (product.get().status() != ProductStatus.ACTIVE) {
                code = RejectionCode.PRODUCT_DISCONTINUED;
                problems.add(item.productId() + " is " + product.get().status() + " in " + order.market());
            }
            if (first == null && code != null) {
                first = code;
            }
        }
        return first == null ? Optional.empty() : Optional.of(new Rejection(first, String.join("; ", problems)));
    }

    private static Optional<Rejection> reject(RejectionCode code, String template, Object... args) {
        return Optional.of(new Rejection(code, template.formatted(args)));
    }
}
