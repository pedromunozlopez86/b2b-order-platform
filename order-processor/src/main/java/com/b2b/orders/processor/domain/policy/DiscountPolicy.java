package com.b2b.orders.processor.domain.policy;

import com.b2b.orders.processor.domain.model.Segment;
import java.math.BigDecimal;

/** WHOLESALE recibe 3 % sobre el subtotal de la línea cuando compra 20 unidades o más de ese producto. */
public final class DiscountPolicy {
    public static final int WHOLESALE_MIN_UNITS = 20;
    public static final BigDecimal WHOLESALE_RATE = new BigDecimal("0.03");

    public BigDecimal rateFor(Segment segment, int quantity) {
        return segment == Segment.WHOLESALE && quantity >= WHOLESALE_MIN_UNITS ? WHOLESALE_RATE : BigDecimal.ZERO;
    }
}
