package com.b2b.orders.processor.application.port.out;

import com.b2b.orders.processor.domain.model.Client;
import java.util.Optional;

public interface ClientCatalog {
    /**
     * @return vacío si el cliente no existe (respuesta definitiva)
     * @throws com.b2b.orders.processor.application.error.ExternalDependencyException si no hubo respuesta definitiva
     */
    Optional<Client> findById(String clientId, String correlationId);
}
