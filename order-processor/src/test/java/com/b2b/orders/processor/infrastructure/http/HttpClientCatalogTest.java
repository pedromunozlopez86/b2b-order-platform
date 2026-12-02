package com.b2b.orders.processor.infrastructure.http;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.processor.application.error.ExternalDependencyException;
import com.b2b.orders.processor.application.error.ExternalDependencyException.Kind;
import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.ClientStatus;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Segment;
import com.b2b.orders.processor.domain.model.TaxRegime;
import com.b2b.orders.processor.infrastructure.config.HttpAdaptersConfigAccess;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.web.client.RestClient;

class HttpClientCatalogTest {

    @RegisterExtension
    static WireMockExtension api = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final String PATH = "/clients/CLI-1";
    private static final String BODY = """
            {"clientId":"CLI-1","name":"Distribuidora","status":"ACTIVE","segment":"WHOLESALE",
             "taxRegime":"GENERAL","market":"MX","creditLimit":1000}""";

    private final HttpTestSupport.RecordingSleeper sleeper = new HttpTestSupport.RecordingSleeper();
    private final HttpTestSupport.RecordingMetrics metrics = new HttpTestSupport.RecordingMetrics();
    private HttpClientCatalog catalog;

    @BeforeEach
    void setUp() {
        catalog = catalog(Duration.ofMillis(500));
    }

    private HttpClientCatalog catalog(Duration readTimeout) {
        RestClient http = HttpAdaptersConfigAccess.restClient(RestClient.builder(),
                HttpTestSupport.endpoint(api.baseUrl(), readTimeout));
        return new HttpClientCatalog(http, new RetryingExecutor(HttpTestSupport.RETRY, metrics, sleeper, () -> 0.5));
    }

    @Test
    void mapsTheClientToleratingUnknownFieldsAndPropagatesTheCorrelationId() {
        api.stubFor(get(PATH).willReturn(okJson(BODY)));

        Optional<Client> client = catalog.findById("CLI-1", "EVT-1");

        assertThat(client).contains(new Client("CLI-1", "Distribuidora", ClientStatus.ACTIVE, Segment.WHOLESALE,
                TaxRegime.GENERAL, Market.MX));
        api.verify(getRequestedFor(urlEqualTo(PATH)).withHeader("X-Correlation-Id", equalTo("EVT-1")));
    }

    @Test
    void notFoundIsADefinitiveAnswerAndIsNotRetried() {
        api.stubFor(get(PATH).willReturn(aResponse().withStatus(404)));

        assertThat(catalog.findById("CLI-1", "EVT-1")).isEmpty();
        api.verify(1, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void recoversFromTransientFailuresWithBackoff() {
        api.stubFor(get(PATH).inScenario("flaky").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("second"));
        api.stubFor(get(PATH).inScenario("flaky").whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(502)).willSetStateTo("third"));
        api.stubFor(get(PATH).inScenario("flaky").whenScenarioStateIs("third").willReturn(okJson(BODY)));

        assertThat(catalog.findById("CLI-1", "EVT-1")).isPresent();
        api.verify(3, getRequestedFor(urlEqualTo(PATH)));
        assertThat(sleeper.sleeps).containsExactly(Duration.ofMillis(200), Duration.ofMillis(400));
        assertThat(metrics.retries).containsExactly("clients-api", "clients-api");
    }

    @Test
    void honoursRetryAfterOn429() {
        api.stubFor(get(PATH).inScenario("rate").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")).willSetStateTo("ok"));
        api.stubFor(get(PATH).inScenario("rate").whenScenarioStateIs("ok").willReturn(okJson(BODY)));

        assertThat(catalog.findById("CLI-1", "EVT-1")).isPresent();
        assertThat(sleeper.sleeps).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void aRetryAfterBeyondTheLocalLimitIsNotAwaitedSoThePartitionIsNotHeld() {
        api.stubFor(get(PATH).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "30")));

        assertThatThrownBy(() -> catalog.findById("CLI-1", "EVT-1"))
                .isInstanceOfSatisfying(ExternalDependencyException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.TRANSIENT);
                    assertThat(e.attempts()).isEqualTo(1);
                });
        assertThat(sleeper.sleeps).isEmpty();
    }

    @Test
    void stopsAfterTheMaximumNumberOfAttempts() {
        api.stubFor(get(PATH).willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> catalog.findById("CLI-1", "EVT-1"))
                .isInstanceOfSatisfying(ExternalDependencyException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.TRANSIENT);
                    assertThat(e.attempts()).isEqualTo(3);
                    assertThat(e.dependency()).isEqualTo("clients-api");
                });
        api.verify(3, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void aTimeoutIsTransient() {
        api.stubFor(get(PATH).willReturn(okJson(BODY).withFixedDelay(1_000)));
        HttpClientCatalog slow = catalog(Duration.ofMillis(150));

        assertThatThrownBy(() -> slow.findById("CLI-1", "EVT-1"))
                .isInstanceOfSatisfying(ExternalDependencyException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.TRANSIENT);
                    assertThat(e.attempts()).isEqualTo(3);
                });
    }

    @Test
    void aClientErrorIsPermanentAndIsNotRetried() {
        api.stubFor(get(PATH).willReturn(aResponse().withStatus(400)));

        assertThatThrownBy(() -> catalog.findById("CLI-1", "EVT-1"))
                .isInstanceOfSatisfying(ExternalDependencyException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.PERMANENT);
                    assertThat(e.attempts()).isEqualTo(1);
                });
        api.verify(1, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void anUnknownEnumValueIsAPermanentContractViolation() {
        api.stubFor(get(PATH).willReturn(okJson(BODY.replace("WHOLESALE", "VIP"))));

        assertThatThrownBy(() -> catalog.findById("CLI-1", "EVT-1"))
                .isInstanceOfSatisfying(ExternalDependencyException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.PERMANENT);
                    assertThat(e.getMessage()).contains("segment", "VIP");
                });
    }

    @Test
    void anUnreadableBodyIsPermanent() {
        api.stubFor(get(PATH).willReturn(okJson("{not json")));

        assertThatThrownBy(() -> catalog.findById("CLI-1", "EVT-1"))
                .isInstanceOfSatisfying(ExternalDependencyException.class,
                        e -> assertThat(e.kind()).isEqualTo(Kind.PERMANENT));
    }
}
