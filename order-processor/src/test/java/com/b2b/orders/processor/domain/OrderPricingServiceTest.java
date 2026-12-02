package com.b2b.orders.processor.domain;

import static com.b2b.orders.processor.domain.Fixtures.client;
import static com.b2b.orders.processor.domain.Fixtures.item;
import static com.b2b.orders.processor.domain.Fixtures.order;
import static com.b2b.orders.processor.domain.Fixtures.product;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Segment;
import com.b2b.orders.processor.domain.model.TaxCategory;
import com.b2b.orders.processor.domain.model.TaxRegime;
import com.b2b.orders.processor.domain.policy.DiscountPolicy;
import com.b2b.orders.processor.domain.policy.TaxPolicy;
import com.b2b.orders.processor.domain.pricing.OrderPricingService;
import com.b2b.orders.processor.domain.pricing.OrderTotals;
import com.b2b.orders.processor.domain.pricing.PricedLine;
import com.b2b.orders.processor.domain.pricing.PricedOrder;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderPricingServiceTest {
    private final OrderPricingService pricing = new OrderPricingService(new TaxPolicy(), new DiscountPolicy());

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @Test
    @DisplayName("ejemplo del enunciado: grandTotal 2100.11 con cada importe intermedio exacto")
    void statementExample() {
        PricedOrder priced = pricing.price(Fixtures.statementExample(), client(Segment.WHOLESALE, TaxRegime.GENERAL, Market.MX),
                Map.of("PRD-001", product("PRD-001", TaxCategory.STANDARD), "PRD-008", product("PRD-008", TaxCategory.STANDARD)));

        PricedLine l1 = priced.lines().get(0);
        assertThat(l1.grossSubtotal()).isEqualTo(bd("852.00"));
        assertThat(l1.discount()).isEqualTo(bd("25.56"));
        assertThat(l1.netSubtotal()).isEqualTo(bd("826.44"));
        assertThat(l1.taxAmount()).isEqualTo(bd("132.23"));
        assertThat(l1.lineTotal()).isEqualTo(bd("958.67"));

        PricedLine l2 = priced.lines().get(1);
        assertThat(l2.discount()).isEqualTo(bd("0.00"));
        assertThat(l2.taxAmount()).isEqualTo(bd("157.44"));
        assertThat(l2.lineTotal()).isEqualTo(bd("1141.44"));

        assertThat(priced.totals()).isEqualTo(new OrderTotals(bd("1836.00"), bd("25.56"), bd("1810.44"), bd("289.67"), bd("2100.11")));
    }

    @Test
    @DisplayName("redondea HALF_UP (0.125 -> 0.13), no HALF_EVEN (que daría 0.12)")
    void roundsHalfUp() {
        PricedOrder priced = pricing.price(order(Market.MX, item("P", 1, "0.125")), client(Segment.RETAIL, TaxRegime.EXEMPT, Market.MX),
                Map.of("P", product("P", TaxCategory.STANDARD)));
        assertThat(priced.totals().grossSubtotal()).isEqualTo(bd("0.13"));
    }

    @Test
    @DisplayName("el impuesto se redondea por línea y el total suma importes ya redondeados")
    void totalsAreSumOfRoundedLines() {
        // net 0.05 x 10 % = 0.005 -> 0.01 por línea; dos líneas = 0.02 (redondear la suma daría 0.01)
        PricedOrder priced = pricing.price(order(Market.PE, item("A", 1, "0.05"), item("B", 1, "0.05")),
                client(Segment.RETAIL, TaxRegime.GENERAL, Market.PE),
                Map.of("A", product("A", TaxCategory.REDUCED), "B", product("B", TaxCategory.REDUCED)));
        assertThat(priced.lines()).allSatisfy(l -> assertThat(l.taxAmount()).isEqualTo(bd("0.01")));
        assertThat(priced.totals().tax()).isEqualTo(bd("0.02"));
        assertThat(priced.totals().grandTotal()).isEqualTo(bd("0.12"));
    }

    @Test
    @DisplayName("WHOLESALE: 19 unidades sin descuento, 20 unidades con 3 %")
    void wholesaleThreshold() {
        var products = Map.of("A", product("A", TaxCategory.EXEMPT), "B", product("B", TaxCategory.EXEMPT));
        PricedOrder priced = pricing.price(order(Market.CO, item("A", 19, "10"), item("B", 20, "10")),
                client(Segment.WHOLESALE, TaxRegime.GENERAL, Market.CO), products);
        assertThat(priced.lines().get(0).discount()).isEqualTo(bd("0.00"));
        assertThat(priced.lines().get(1).discount()).isEqualTo(bd("6.00"));
        assertThat(priced.lines().get(1).netSubtotal()).isEqualTo(bd("194.00"));
    }

    @Test
    @DisplayName("RETAIL nunca recibe descuento por volumen")
    void retailHasNoDiscount() {
        PricedOrder priced = pricing.price(order(Market.MX, item("A", 500, "1")), client(Segment.RETAIL, TaxRegime.GENERAL, Market.MX),
                Map.of("A", product("A", TaxCategory.STANDARD)));
        assertThat(priced.totals().discount()).isEqualTo(bd("0.00"));
        assertThat(priced.totals().tax()).isEqualTo(bd("80.00"));
    }

    @Test
    @DisplayName("cliente EXEMPT: impuesto 0 aunque el producto sea STANDARD")
    void exemptClientPaysNoTax() {
        PricedOrder priced = pricing.price(order(Market.CO, item("A", 2, "4500")), client(Segment.RETAIL, TaxRegime.EXEMPT, Market.CO),
                Map.of("A", product("A", TaxCategory.STANDARD)));
        assertThat(priced.totals().tax()).isEqualTo(bd("0.00"));
        assertThat(priced.totals().grandTotal()).isEqualTo(bd("9000.00"));
    }
}
