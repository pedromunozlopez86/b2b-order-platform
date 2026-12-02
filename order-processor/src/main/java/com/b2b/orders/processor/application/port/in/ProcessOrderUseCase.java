package com.b2b.orders.processor.application.port.in;

import com.b2b.orders.processor.application.model.ProcessingOutcome;
import com.b2b.orders.processor.domain.validation.UnvalidatedOrder;

/**
 * Procesa un evento orders.created.v1. Termina normalmente (el offset puede confirmarse) o lanza:
 * InvalidOrderException, ProcessingException (DLT) o un error de infraestructura (reintento del contenedor).
 */
public interface ProcessOrderUseCase {
    ProcessingOutcome process(UnvalidatedOrder order);
}
