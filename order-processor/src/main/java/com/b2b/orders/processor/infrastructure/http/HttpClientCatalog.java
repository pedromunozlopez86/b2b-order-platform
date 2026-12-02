package com.b2b.orders.processor.infrastructure.http;

import static com.b2b.orders.processor.infrastructure.http.HttpResponses.requiredEnum;
import static com.b2b.orders.processor.infrastructure.http.HttpResponses.requiredText;

import com.b2b.orders.processor.application.port.out.ClientCatalog;
import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.ClientStatus;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Segment;
import com.b2b.orders.processor.domain.model.TaxRegime;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Adaptador de clients-api (contracts/openapi/clients-api.yaml). */
public final class HttpClientCatalog implements ClientCatalog {

    static final String DEPENDENCY = "clients-api";

    private final RestClient http;
    private final RetryingExecutor retry;

    public HttpClientCatalog(RestClient http, RetryingExecutor retry) {
        this.http = http;
        this.retry = retry;
    }

    @Override
    public Optional<Client> findById(String clientId, String correlationId) {
        return retry.execute(DEPENDENCY, () -> HttpResponses.attempt(DEPENDENCY, () -> fetch(clientId, correlationId)));
    }

    private Optional<Client> fetch(String clientId, String correlationId) {
        return http.get()
                .uri("/clients/{clientId}", clientId)
                .accept(MediaType.APPLICATION_JSON)
                .header(CorrelationHeaders.CORRELATION_ID, correlationId)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status == 404) {
                        return Optional.empty();
                    }
                    if (status != 200) {
                        throw HttpResponses.classify(DEPENDENCY, response);
                    }
                    ClientResponse body = response.bodyTo(ClientResponse.class);
                    if (body == null) {
                        throw HttpCallException.permanentFailure(DEPENDENCY + " returned an empty body", null);
                    }
                    return Optional.of(body.toDomain());
                });
    }

    record ClientResponse(String clientId, String name, String status, String segment, String taxRegime, String market) {

        Client toDomain() {
            return new Client(
                    requiredText(DEPENDENCY, "clientId", clientId),
                    name,
                    requiredEnum(DEPENDENCY, "status", status, ClientStatus.class),
                    requiredEnum(DEPENDENCY, "segment", segment, Segment.class),
                    requiredEnum(DEPENDENCY, "taxRegime", taxRegime, TaxRegime.class),
                    requiredEnum(DEPENDENCY, "market", market, Market.class));
        }
    }
}
