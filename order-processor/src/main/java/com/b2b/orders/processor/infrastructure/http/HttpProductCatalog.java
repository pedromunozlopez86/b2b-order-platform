package com.b2b.orders.processor.infrastructure.http;

import static com.b2b.orders.processor.infrastructure.http.HttpResponses.requiredEnum;
import static com.b2b.orders.processor.infrastructure.http.HttpResponses.requiredText;

import com.b2b.orders.processor.application.error.ExternalDependencyException;
import com.b2b.orders.processor.application.error.ExternalDependencyException.Kind;
import com.b2b.orders.processor.application.port.out.ProductCatalog;
import com.b2b.orders.processor.application.port.out.ProductLookup;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Product;
import com.b2b.orders.processor.domain.model.ProductStatus;
import com.b2b.orders.processor.domain.model.TaxCategory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Adaptador de products-api. Consulta los productos de un pedido en paralelo con virtual threads, con un tope de
 * concurrencia por pedido para no saturar la API, y propaga el MDC a cada hilo (los logs conservan orderId/eventId).
 * StructuredTaskScope sería la opción natural, pero en Java 21 es preview.
 */
public final class HttpProductCatalog implements ProductCatalog, AutoCloseable {

    static final String DEPENDENCY = "products-api";

    private final RestClient http;
    private final RetryingExecutor retry;
    private final int maxParallelism;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public HttpProductCatalog(RestClient http, RetryingExecutor retry, int maxParallelism) {
        this.http = http;
        this.retry = retry;
        this.maxParallelism = maxParallelism;
    }

    @Override
    public Map<String, ProductLookup> findAll(List<String> productIds, Market market, String correlationId) {
        Semaphore permits = new Semaphore(maxParallelism);
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        List<Future<ProductLookup>> futures = new ArrayList<>(productIds.size());
        for (String productId : productIds) {
            futures.add(executor.submit(withMdc(mdc, () -> {
                permits.acquire();
                try {
                    return lookup(productId, market, correlationId);
                } finally {
                    permits.release();
                }
            })));
        }

        Map<String, ProductLookup> results = new LinkedHashMap<>();
        for (int i = 0; i < productIds.size(); i++) {
            String productId = productIds.get(i);
            try {
                results.put(productId, futures.get(i).get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                futures.forEach(f -> f.cancel(true));
                results.put(productId, failed(productId, Kind.TRANSIENT, "interrupted", e));
            } catch (ExecutionException e) {
                results.put(productId, failed(productId, Kind.PERMANENT, "unexpected error: " + e.getCause(), e.getCause()));
            }
        }
        return results;
    }

    private ProductLookup lookup(String productId, Market market, String correlationId) {
        try {
            Optional<Product> product = retry.execute(DEPENDENCY,
                    () -> HttpResponses.attempt(DEPENDENCY, () -> fetch(productId, market, correlationId)));
            return product.<ProductLookup>map(ProductLookup.Found::new).orElseGet(() -> new ProductLookup.NotFound(productId));
        } catch (ExternalDependencyException e) {
            return new ProductLookup.Failed(productId, e);
        }
    }

    private Optional<Product> fetch(String productId, Market market, String correlationId) {
        return http.get()
                .uri(b -> b.path("/products/{productId}").queryParam("market", market.name()).build(productId))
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
                    ProductResponse body = response.bodyTo(ProductResponse.class);
                    if (body == null) {
                        throw HttpCallException.permanentFailure(DEPENDENCY + " returned an empty body", null);
                    }
                    return Optional.of(body.toDomain());
                });
    }

    private static ProductLookup failed(String productId, Kind kind, String message, Throwable cause) {
        return new ProductLookup.Failed(productId, new ExternalDependencyException(DEPENDENCY, kind, 1, message, cause));
    }

    private static <T> Callable<T> withMdc(Map<String, String> mdc, Callable<T> task) {
        return () -> {
            if (mdc != null) {
                MDC.setContextMap(mdc);
            }
            try {
                return task.call();
            } finally {
                MDC.clear();
            }
        };
    }

    @Override
    public void close() {
        executor.close();
    }

    record ProductResponse(String productId, String name, String sku, String status, String taxCategory) {

        Product toDomain() {
            return new Product(
                    requiredText(DEPENDENCY, "productId", productId),
                    name,
                    sku,
                    requiredEnum(DEPENDENCY, "status", status, ProductStatus.class),
                    requiredEnum(DEPENDENCY, "taxCategory", taxCategory, TaxCategory.class));
        }
    }
}
