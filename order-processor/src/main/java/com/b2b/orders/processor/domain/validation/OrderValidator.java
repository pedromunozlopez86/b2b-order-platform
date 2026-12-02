package com.b2b.orders.processor.domain.validation;

import com.b2b.orders.processor.domain.model.Currency;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.OrderItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Valida el contrato de entrada y reporta todas las violaciones juntas (diagnóstico en un solo paso). */
public final class OrderValidator {

    public Order validate(UnvalidatedOrder raw) {
        List<String> v = new ArrayList<>();
        requireText(raw.eventId(), "eventId", v);
        requireText(raw.orderId(), "orderId", v);
        requireText(raw.clientId(), "clientId", v);
        if (raw.eventVersion() == null) {
            v.add("eventVersion is required");
        } else if (raw.eventVersion() < 1) {
            v.add("eventVersion must be >= 1");
        }

        Optional<Market> market = Optional.empty();
        if (isBlank(raw.market())) {
            v.add("market is required");
        } else {
            market = Market.parse(raw.market());
            if (market.isEmpty()) {
                v.add("market " + raw.market() + " is not supported (MX, CO, PE)");
            }
        }
        Currency currency = null;
        if (isBlank(raw.currency())) {
            v.add("currency is required");
        } else {
            currency = parseCurrency(raw.currency());
            if (currency == null) {
                v.add("currency " + raw.currency() + " is not supported");
            } else if (market.isPresent() && market.get().currency() != currency) {
                v.add("currency " + currency + " does not match market " + market.get() + " (expected " + market.get().currency() + ")");
            }
        }

        Instant occurredAt = null;
        if (raw.occurredAt() != null) {
            try {
                occurredAt = Instant.parse(raw.occurredAt());
            } catch (DateTimeParseException e) {
                v.add("occurredAt must be an ISO-8601 instant");
            }
        }

        List<OrderItem> items = validateItems(raw.items(), v);

        if (!v.isEmpty()) {
            throw new InvalidOrderException(v);
        }
        return new Order(raw.eventId(), raw.eventVersion(), occurredAt, raw.orderId(), market.orElseThrow(), currency,
                raw.clientId(), raw.channel(), items);
    }

    private static List<OrderItem> validateItems(List<UnvalidatedOrder.Item> raw, List<String> v) {
        if (raw == null || raw.isEmpty()) {
            v.add("items must contain at least one element");
            return List.of();
        }
        List<OrderItem> items = new ArrayList<>(raw.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < raw.size(); i++) {
            UnvalidatedOrder.Item it = raw.get(i);
            String at = "items[" + i + "]";
            if (it == null) {
                v.add(at + " must not be null");
                continue;
            }
            boolean ok = true;
            if (isBlank(it.productId())) {
                v.add(at + ".productId is required");
                ok = false;
            } else if (!seen.add(it.productId())) {
                v.add(at + ".productId " + it.productId() + " is repeated");
                ok = false;
            }
            if (it.quantity() == null || it.quantity() <= 0) {
                v.add(at + ".quantity must be an integer greater than zero");
                ok = false;
            }
            if (it.unitPrice() == null || it.unitPrice().compareTo(BigDecimal.ZERO) < 0) {
                v.add(at + ".unitPrice must be greater than or equal to zero");
                ok = false;
            }
            if (ok) {
                items.add(new OrderItem(it.productId(), it.quantity(), it.unitPrice()));
            }
        }
        return items;
    }

    private static Currency parseCurrency(String raw) {
        for (Currency c : Currency.values()) {
            if (c.name().equals(raw)) {
                return c;
            }
        }
        return null;
    }

    private static void requireText(String value, String field, List<String> v) {
        if (isBlank(value)) {
            v.add(field + " is required");
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
