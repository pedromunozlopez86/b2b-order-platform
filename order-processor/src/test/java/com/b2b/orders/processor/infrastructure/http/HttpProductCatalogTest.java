package com.b2b.orders.processor.infrastructure.http;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.processor.application.error.ExternalDependencyException.Kind;
import com.b2b.orders.processor.application.port.out.ProductLookup;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.ProductStatus;
import com.b2b.orders.processor.domain.model.TaxCategory;
import com.b2b.orders.processor.infrastructure.config.HttpAdaptersConfigAccess;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

class HttpProductCatalogTest {

    @RegisterExtension
    static WireMockExtension api = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private final HttpTestSupport.RecordingMetrics metrics = new HttpTestSupport.RecordingMetrics();
    private HttpProductCatalog catalog;

    @BeforeEach
    void setUp() {
        RestClient http = HttpAdaptersConfigAccess.restClient(RestClient.builder(),
                HttpTestSupport.endpoint(api.baseUrl(), Duration.ofMillis(500)));
        catalog = new HttpProductCatalog(http,
                new RetryingExecutor(HttpTestSupport.RETRY, metrics, new HttpTestSupport.RecordingSleeper(), () -> 0.5), 4);
    }

    @AfterEach
    void tearDown() {
        catalog.close();
        MDC.clear();
    }

    private static String product(String id, String status, String category) {
        return """
                {"productId":"%s","name":"Producto","sku":"SKU-%s","status":"%s","taxCategory":"%s"}"""
                .formatted(id, id, status, category);
    }

    @Test
    void returnsADefinitiveAnswerPerProductEvenWhenOneOfThemFails() {
        api.stubFor(get(urlPathEqualTo("/products/PRD-001")).withQueryParam("market", equalTo("MX"))
                .willReturn(okJson(product("PRD-001", "ACTIVE", "STANDARD"))));
        api.stubFor(get(urlPathEqualTo("/products/PRD-002")).willReturn(okJson(product("PRD-002", "DISCONTINUED", "REDUCED"))));
        api.stubFor(get(urlPathEqualTo("/products/PRD-404")).willReturn(aResponse().withStatus(404)));
        api.stubFor(get(urlPathEqualTo("/products/PRD-503")).willReturn(aResponse().withStatus(503)));

        Map<String, ProductLookup> result = catalog.findAll(List.of("PRD-001", "PRD-002", "PRD-404", "PRD-503"),
                Market.MX, "EVT-1");

        assertThat(result).containsOnlyKeys("PRD-001", "PRD-002", "PRD-404", "PRD-503");
        assertThat(result.get("PRD-001")).isInstanceOfSatisfying(ProductLookup.Found.class,
                f -> assertThat(f.product().taxCategory()).isEqualTo(TaxCategory.STANDARD));
        assertThat(result.get("PRD-002")).isInstanceOfSatisfying(ProductLookup.Found.class,
                f -> assertThat(f.product().status()).isEqualTo(ProductStatus.DISCONTINUED));
        assertThat(result.get("PRD-404")).isInstanceOf(ProductLookup.NotFound.class);
        assertThat(result.get("PRD-503")).isInstanceOfSatisfying(ProductLookup.Failed.class, f -> {
            assertThat(f.error().kind()).isEqualTo(Kind.TRANSIENT);
            assertThat(f.error().attempts()).isEqualTo(3);
        });
        api.verify(getRequestedFor(urlPathEqualTo("/products/PRD-001")).withHeader("X-Correlation-Id", equalTo("EVT-1")));
    }

    @Test
    void propagatesTheMdcToTheVirtualThreadsOfTheFanOut() {
        api.stubFor(get(urlPathEqualTo("/products/PRD-001")).inScenario("flaky").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("ok"));
        api.stubFor(get(urlPathEqualTo("/products/PRD-001")).inScenario("flaky").whenScenarioStateIs("ok")
                .willReturn(okJson(product("PRD-001", "ACTIVE", "STANDARD"))));
        MDC.put("orderId", "ORD-77");

        Map<String, ProductLookup> result = catalog.findAll(List.of("PRD-001"), Market.CO, "EVT-1");

        assertThat(result.get("PRD-001")).isInstanceOf(ProductLookup.Found.class);
        assertThat(metrics.mdcOrderIds).containsExactly("ORD-77");
    }
}
