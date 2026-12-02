package com.b2b.orders.processor.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.TaxCategory;
import com.b2b.orders.processor.domain.model.TaxRegime;
import com.b2b.orders.processor.domain.policy.TaxPolicy;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class TaxPolicyTest {
    private final TaxPolicy policy = new TaxPolicy();

    @ParameterizedTest(name = "{0} {1} = {2}")
    @CsvSource({
        "MX, STANDARD, 0.16", "MX, REDUCED, 0.08", "MX, EXEMPT, 0",
        "CO, STANDARD, 0.19", "CO, REDUCED, 0.05", "CO, EXEMPT, 0",
        "PE, STANDARD, 0.18", "PE, REDUCED, 0.10", "PE, EXEMPT, 0"
    })
    void ratesByMarketAndCategory(Market market, TaxCategory category, BigDecimal expected) {
        assertThat(policy.rateFor(market, category, TaxRegime.GENERAL)).isEqualByComparingTo(expected);
        assertThat(policy.rateFor(market, category, TaxRegime.SIMPLIFIED)).isEqualByComparingTo(expected);
    }

    @ParameterizedTest
    @EnumSource(TaxCategory.class)
    void exemptRegimeOverridesCategory(TaxCategory category) {
        for (Market market : Market.values()) {
            assertThat(policy.rateFor(market, category, TaxRegime.EXEMPT)).isEqualByComparingTo("0");
        }
    }
}
