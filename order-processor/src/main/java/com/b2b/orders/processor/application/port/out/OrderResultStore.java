package com.b2b.orders.processor.application.port.out;

import com.b2b.orders.processor.application.model.ProcessingResult;
import com.b2b.orders.processor.domain.model.Order;

public interface OrderResultStore {

    /** Lectura previa para no llamar a las APIs ante un duplicado evidente. Es solo una optimización. */
    StoreVerdict precheck(Order order);

    /**
     * Persiste de forma atómica el resultado, la marca de evento procesado y el evento de salida (outbox).
     * La garantía de idempotencia vive aquí (índices únicos + escritura condicional), no en el precheck.
     */
    StoreVerdict save(ProcessingResult result);
}
