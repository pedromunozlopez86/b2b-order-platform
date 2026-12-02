package com.b2b.orders.processor.infrastructure.config;

import org.springframework.web.client.RestClient;

/** Expone a los tests la misma construcción de RestClient (timeouts, HTTP/1.1) que usa producción. */
public final class HttpAdaptersConfigAccess {

    private HttpAdaptersConfigAccess() {
    }

    public static RestClient restClient(RestClient.Builder builder, ProcessorProperties.Endpoint endpoint) {
        return HttpAdaptersConfig.restClient(builder, endpoint);
    }
}
