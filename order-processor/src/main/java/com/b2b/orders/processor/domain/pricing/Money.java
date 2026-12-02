package com.b2b.orders.processor.domain.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Regla única de redondeo monetario del enunciado: 2 decimales, HALF_UP. */
public final class Money {
    public static final int SCALE = 2;
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);

    private Money() {
    }

    public static BigDecimal round(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
