package com.b2b.orders.processor.domain.policy;

import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.TaxCategory;
import com.b2b.orders.processor.domain.model.TaxRegime;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

/** Tasas por mercado y categoría. Un cliente EXEMPT tributa 0 % sin importar la categoría. */
public final class TaxPolicy {
    private static final Map<Market, Map<TaxCategory, BigDecimal>> RATES = new EnumMap<>(Market.class);

    static {
        RATES.put(Market.MX, rates("0.16", "0.08"));
        RATES.put(Market.CO, rates("0.19", "0.05"));
        RATES.put(Market.PE, rates("0.18", "0.10"));
    }

    private static Map<TaxCategory, BigDecimal> rates(String standard, String reduced) {
        Map<TaxCategory, BigDecimal> m = new EnumMap<>(TaxCategory.class);
        m.put(TaxCategory.STANDARD, new BigDecimal(standard));
        m.put(TaxCategory.REDUCED, new BigDecimal(reduced));
        m.put(TaxCategory.EXEMPT, BigDecimal.ZERO);
        return m;
    }

    public BigDecimal rateFor(Market market, TaxCategory category, TaxRegime regime) {
        if (regime == TaxRegime.EXEMPT) {
            return BigDecimal.ZERO;
        }
        return RATES.get(market).get(category);
    }
}
