package com.b2b.orders.processor.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.processor.domain.model.Currency;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.validation.InvalidOrderException;
import com.b2b.orders.processor.domain.validation.OrderValidator;
import com.b2b.orders.processor.domain.validation.UnvalidatedOrder;
import com.b2b.orders.processor.domain.validation.UnvalidatedOrder.Item;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OrderValidatorTest {
    private final OrderValidator validator = new OrderValidator();

    private static UnvalidatedOrder valid() {
        return new UnvalidatedOrder("EVT-1", 1L, "2026-09-18T15:42:10Z", "ORD-1", "MX", "MXN", "CLI-1", "C1",
                List.of(new Item("PRD-001", 24, new BigDecimal("35.5")), new Item("PRD-008", 12, new BigDecimal("82.0"))));
    }

    private static UnvalidatedOrder withItems(List<Item> items) {
        UnvalidatedOrder v = valid();
        return new UnvalidatedOrder(v.eventId(), v.eventVersion(), v.occurredAt(), v.orderId(), v.market(), v.currency(), v.clientId(),
                v.channel(), items);
    }

    private List<String> violationsOf(UnvalidatedOrder raw) {
        try {
            validator.validate(raw);
            return List.of();
        } catch (InvalidOrderException e) {
            return e.violations();
        }
    }

    @Test
    void validOrderIsMappedToDomain() {
        Order order = validator.validate(valid());
        assertThat(order.market()).isEqualTo(Market.MX);
        assertThat(order.currency()).isEqualTo(Currency.MXN);
        assertThat(order.eventVersion()).isEqualTo(1L);
        assertThat(order.items()).hasSize(2);
    }

    @Test
    void reportsEveryMissingFieldAtOnce() {
        var violations = violationsOf(new UnvalidatedOrder(null, null, null, " ", null, null, null, null, null));
        assertThat(violations).contains("eventId is required", "orderId is required", "clientId is required", "eventVersion is required",
                "market is required", "currency is required", "items must contain at least one element");
    }

    @ParameterizedTest(name = "{0}/{1} => {2}")
    @CsvSource({
        "MX, COP, does not match market MX",
        "CO, MXN, does not match market CO",
        "AR, ARS, market AR is not supported",
        "PE, USD, currency USD is not supported"
    })
    void marketAndCurrency(String market, String currency, String expected) {
        UnvalidatedOrder v = valid();
        var raw = new UnvalidatedOrder(v.eventId(), 1L, null, v.orderId(), market, currency, v.clientId(), null, v.items());
        assertThat(violationsOf(raw)).anyMatch(s -> s.contains(expected));
    }

    @Test
    void eventVersionMustBePositive() {
        UnvalidatedOrder v = valid();
        var raw = new UnvalidatedOrder(v.eventId(), 0L, null, v.orderId(), "MX", "MXN", v.clientId(), null, v.items());
        assertThat(violationsOf(raw)).containsExactly("eventVersion must be >= 1");
    }

    @Test
    void itemRules() {
        var violations = violationsOf(withItems(Arrays.asList(
                new Item("PRD-001", 1, BigDecimal.ONE),
                new Item("PRD-001", 1, BigDecimal.ONE),
                new Item("PRD-002", 0, BigDecimal.ONE),
                new Item("PRD-003", 1, new BigDecimal("-0.01")),
                new Item(null, 1, BigDecimal.ONE),
                null)));
        assertThat(violations).containsExactly(
                "items[1].productId PRD-001 is repeated",
                "items[2].quantity must be an integer greater than zero",
                "items[3].unitPrice must be greater than or equal to zero",
                "items[4].productId is required",
                "items[5] must not be null");
    }

    @Test
    void zeroPriceIsAllowed() {
        assertThat(violationsOf(withItems(List.of(new Item("PRD-001", 1, BigDecimal.ZERO))))).isEmpty();
    }

    @Test
    void invalidOccurredAt() {
        UnvalidatedOrder v = valid();
        var raw = new UnvalidatedOrder(v.eventId(), 1L, "ayer", v.orderId(), "MX", "MXN", v.clientId(), null, v.items());
        assertThatThrownBy(() -> validator.validate(raw)).isInstanceOf(InvalidOrderException.class).hasMessageContaining("occurredAt");
    }
}
