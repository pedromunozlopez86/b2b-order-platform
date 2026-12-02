package com.b2b.orders.processor.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.processor.application.error.ErrorCategory;
import com.b2b.orders.processor.application.error.ExternalDependencyException;
import com.b2b.orders.processor.application.error.ExternalDependencyException.Kind;
import com.b2b.orders.processor.application.error.TechnicalFailureException;
import com.b2b.orders.processor.application.error.VersionConflictException;
import com.b2b.orders.processor.application.model.ProcessingOutcome;
import com.b2b.orders.processor.application.model.ProcessingResult;
import com.b2b.orders.processor.application.port.out.ClientCatalog;
import com.b2b.orders.processor.application.port.out.OrderResultStore;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.application.port.out.ProductCatalog;
import com.b2b.orders.processor.application.port.out.ProductLookup;
import com.b2b.orders.processor.application.port.out.StoreVerdict;
import com.b2b.orders.processor.application.service.OrderProcessingService;
import com.b2b.orders.processor.domain.Fixtures;
import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.ClientStatus;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.OrderStatus;
import com.b2b.orders.processor.domain.model.Product;
import com.b2b.orders.processor.domain.model.ProductStatus;
import com.b2b.orders.processor.domain.model.RejectionCode;
import com.b2b.orders.processor.domain.model.Segment;
import com.b2b.orders.processor.domain.model.TaxCategory;
import com.b2b.orders.processor.domain.model.TaxRegime;
import com.b2b.orders.processor.domain.policy.DiscountPolicy;
import com.b2b.orders.processor.domain.policy.EligibilityPolicy;
import com.b2b.orders.processor.domain.policy.TaxPolicy;
import com.b2b.orders.processor.domain.pricing.OrderPricingService;
import com.b2b.orders.processor.domain.validation.InvalidOrderException;
import com.b2b.orders.processor.domain.validation.OrderValidator;
import com.b2b.orders.processor.domain.validation.UnvalidatedOrder;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OrderProcessingServiceTest {

    private static final Instant NOW = Instant.parse("2026-05-10T15:00:00Z");

    private final FakeClients clients = new FakeClients();
    private final FakeProducts products = new FakeProducts();
    private final FakeStore store = new FakeStore();
    private final List<String> dispatched = new ArrayList<>();
    private final RecordingMetrics metrics = new RecordingMetrics();
    private RuntimeException dispatchFailure;
    private OrderProcessingService service;

    @BeforeEach
    void setUp() {
        AtomicInteger seq = new AtomicInteger();
        service = new OrderProcessingService(new OrderValidator(), new EligibilityPolicy(),
                new OrderPricingService(new TaxPolicy(), new DiscountPolicy()), clients, products, store,
                id -> {
                    if (dispatchFailure != null) {
                        throw dispatchFailure;
                    }
                    dispatched.add(id);
                }, metrics, () -> "OUT-" + seq.incrementAndGet(), Clock.fixed(NOW, ZoneOffset.UTC));
        clients.put(new Client("CLI-99821", "Distribuidora", ClientStatus.ACTIVE, Segment.WHOLESALE, TaxRegime.GENERAL,
                Market.MX));
        products.found(Fixtures.product("PRD-001", TaxCategory.STANDARD));
        products.found(Fixtures.product("PRD-008", TaxCategory.STANDARD));
    }

    @Test
    void approvesTheStatementExampleAndPublishesThroughTheOutbox() {
        ProcessingOutcome outcome = service.process(statementEvent());

        assertThat(outcome.type()).isEqualTo(ProcessingOutcome.Type.PROCESSED);
        assertThat(outcome.status()).isEqualTo(OrderStatus.APPROVED);
        ProcessingResult saved = store.lastSaved();
        assertThat(saved.pricing().totals().grandTotal()).isEqualByComparingTo("2100.11");
        assertThat(saved.outboundEvent().eventVersion()).isEqualTo(3);
        assertThat(saved.outboundEvent().sourceEventId()).isEqualTo("01HX7Q");
        assertThat(saved.outboundEvent().reason()).isNull();
        assertThat(dispatched).containsExactly(saved.outboundEvent().eventId());
        assertThat(metrics.processed).containsExactly(OrderStatus.APPROVED);
        assertThat(clients.correlationIds).containsExactly("01HX7Q");
    }

    @Test
    void rejectsWithoutQueryingProductsWhenTheClientDoesNotExist() {
        clients.clear();

        service.process(statementEvent());

        ProcessingResult saved = store.lastSaved();
        assertThat(saved.status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(saved.rejection().code()).isEqualTo(RejectionCode.CLIENT_NOT_FOUND);
        assertThat(saved.outboundEvent().totals()).isNull();
        assertThat(saved.outboundEvent().reason().code()).isEqualTo(RejectionCode.CLIENT_NOT_FOUND);
        assertThat(products.calls).isZero();
    }

    @Test
    void rejectsABlockedClientWithoutQueryingProducts() {
        clients.put(new Client("CLI-99821", "X", ClientStatus.BLOCKED, Segment.RETAIL, TaxRegime.GENERAL, Market.MX));

        service.process(statementEvent());

        assertThat(store.lastSaved().rejection().code()).isEqualTo(RejectionCode.CLIENT_BLOCKED);
        assertThat(products.calls).isZero();
    }

    @Test
    void aDefinitiveProductNotFoundRejectsEvenIfAnotherProductFailedTransiently() {
        products.notFound("PRD-001");
        products.failed("PRD-008", Kind.TRANSIENT);

        ProcessingOutcome outcome = service.process(statementEvent());

        assertThat(outcome.status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(store.lastSaved().rejection().code()).isEqualTo(RejectionCode.PRODUCT_NOT_FOUND);
    }

    @Test
    void discontinuedProductRejects() {
        products.found(new Product("PRD-008", "P", "S", ProductStatus.DISCONTINUED, TaxCategory.STANDARD));

        service.process(statementEvent());

        assertThat(store.lastSaved().rejection().code()).isEqualTo(RejectionCode.PRODUCT_DISCONTINUED);
    }

    @Test
    void exhaustedTransientProductFailurePersistsTechnicalFailureAndGoesToTheDlt() {
        products.failed("PRD-008", Kind.TRANSIENT);

        assertThatThrownBy(() -> service.process(statementEvent()))
                .isInstanceOfSatisfying(TechnicalFailureException.class, e -> {
                    assertThat(e.category()).isEqualTo(ErrorCategory.EXTERNAL_TRANSIENT);
                    assertThat(e.attempts()).isEqualTo(3);
                    assertThat(e.component()).isEqualTo("order-processor/products-api");
                });
        ProcessingResult saved = store.lastSaved();
        assertThat(saved.status()).isEqualTo(OrderStatus.TECHNICAL_FAILURE);
        assertThat(saved.outboundEvent()).isNull();
        assertThat(dispatched).isEmpty();
        assertThat(metrics.processed).containsExactly(OrderStatus.TECHNICAL_FAILURE);
    }

    @Test
    void aPermanentFailureWinsOverATransientOneBecauseARedriveWouldNotHelp() {
        products.failed("PRD-001", Kind.TRANSIENT);
        products.failed("PRD-008", Kind.PERMANENT);

        assertThatThrownBy(() -> service.process(statementEvent()))
                .isInstanceOfSatisfying(TechnicalFailureException.class,
                        e -> assertThat(e.category()).isEqualTo(ErrorCategory.EXTERNAL_PERMANENT));
    }

    @Test
    void clientsApiUnavailableIsATechnicalFailure() {
        clients.failWith(new ExternalDependencyException("clients-api", Kind.TRANSIENT, 3, "503", null));

        assertThatThrownBy(() -> service.process(statementEvent())).isInstanceOf(TechnicalFailureException.class);
        assertThat(store.lastSaved().status()).isEqualTo(OrderStatus.TECHNICAL_FAILURE);
        assertThat(store.lastSaved().client()).isNull();
        assertThat(products.calls).isZero();
    }

    @Test
    void anObviousDuplicateIsIgnoredWithoutCallingTheApis() {
        store.precheck = StoreVerdict.of(StoreVerdict.Kind.DUPLICATE, "01HX7Q", 3L);

        ProcessingOutcome outcome = service.process(statementEvent());

        assertThat(outcome.type()).isEqualTo(ProcessingOutcome.Type.DUPLICATE);
        assertThat(clients.correlationIds).isEmpty();
        assertThat(store.saved).isEmpty();
        assertThat(metrics.duplicates).containsExactly(ProcessingMetrics.DuplicateType.EVENT_ID);
    }

    @Test
    void aStaleVersionIsIgnored() {
        store.precheck = StoreVerdict.of(StoreVerdict.Kind.STALE, "EVT-NEWER", 5L);

        assertThat(service.process(statementEvent()).type()).isEqualTo(ProcessingOutcome.Type.STALE);
        assertThat(metrics.duplicates).containsExactly(ProcessingMetrics.DuplicateType.STALE);
        assertThat(store.saved).isEmpty();
    }

    @Test
    void aVersionConflictDetectedUpFrontGoesToTheDltWithoutCallingTheApis() {
        store.precheck = StoreVerdict.of(StoreVerdict.Kind.CONFLICT, "EVT-OTHER", 3L);

        assertThatThrownBy(() -> service.process(statementEvent()))
                .isInstanceOfSatisfying(VersionConflictException.class, e -> {
                    assertThat(e.category()).isEqualTo(ErrorCategory.VERSION_CONFLICT);
                    assertThat(e.getMessage()).contains("EVT-OTHER", "01HX7Q");
                });
        assertThat(clients.correlationIds).isEmpty();
    }

    @Test
    void losingTheRaceAtSaveTimeIsResolvedByTheStoreVerdict() {
        store.onSave = StoreVerdict.of(StoreVerdict.Kind.DUPLICATE, "01HX7Q", 3L);

        ProcessingOutcome outcome = service.process(statementEvent());

        assertThat(outcome.type()).isEqualTo(ProcessingOutcome.Type.DUPLICATE);
        assertThat(dispatched).isEmpty();
        assertThat(metrics.processed).isEmpty();
    }

    @Test
    void aConflictDetectedAtSaveTimeGoesToTheDlt() {
        store.onSave = StoreVerdict.of(StoreVerdict.Kind.CONFLICT, "EVT-OTHER", 3L);

        assertThatThrownBy(() -> service.process(statementEvent())).isInstanceOf(VersionConflictException.class);
        assertThat(dispatched).isEmpty();
    }

    @Test
    void aFailedInlineDispatchDoesNotFailTheEventBecauseTheRelayWillPublishIt() {
        dispatchFailure = new IllegalStateException("kafka down");

        ProcessingOutcome outcome = service.process(statementEvent());

        assertThat(outcome.status()).isEqualTo(OrderStatus.APPROVED);
        assertThat(store.saved).hasSize(1);
    }

    @Test
    void anInvalidContractFailsBeforeAnySideEffect() {
        UnvalidatedOrder invalid = new UnvalidatedOrder("E", null, null, "ORD", "MX", "COP", "CLI", null, List.of());

        assertThatThrownBy(() -> service.process(invalid)).isInstanceOf(InvalidOrderException.class);
        assertThat(store.prechecks).isZero();
        assertThat(clients.correlationIds).isEmpty();
    }

    private static UnvalidatedOrder statementEvent() {
        return new UnvalidatedOrder("01HX7Q", 3L, "2026-05-10T14:30:00Z", "ORD-2026-000123", "MX", "MXN", "CLI-99821",
                "DISTRIBUTOR_PORTAL", List.of(
                        new UnvalidatedOrder.Item("PRD-001", 24, new BigDecimal("35.50")),
                        new UnvalidatedOrder.Item("PRD-008", 12, new BigDecimal("82.00"))));
    }

    private static final class FakeClients implements ClientCatalog {
        private final Map<String, Client> clients = new HashMap<>();
        private final List<String> correlationIds = new ArrayList<>();
        private RuntimeException failure;

        void put(Client c) {
            clients.put(c.clientId(), c);
        }

        void clear() {
            clients.clear();
        }

        void failWith(RuntimeException e) {
            failure = e;
        }

        @Override
        public Optional<Client> findById(String clientId, String correlationId) {
            correlationIds.add(correlationId);
            if (failure != null) {
                throw failure;
            }
            return Optional.ofNullable(clients.get(clientId));
        }
    }

    private static final class FakeProducts implements ProductCatalog {
        private final Map<String, ProductLookup> lookups = new HashMap<>();
        private int calls;

        void found(Product p) {
            lookups.put(p.productId(), new ProductLookup.Found(p));
        }

        void notFound(String id) {
            lookups.put(id, new ProductLookup.NotFound(id));
        }

        void failed(String id, Kind kind) {
            lookups.put(id, new ProductLookup.Failed(id, new ExternalDependencyException("products-api", kind, 3, "boom", null)));
        }

        @Override
        public Map<String, ProductLookup> findAll(List<String> productIds, Market market, String correlationId) {
            calls++;
            Map<String, ProductLookup> out = new LinkedHashMap<>();
            productIds.forEach(id -> out.put(id, lookups.getOrDefault(id, new ProductLookup.NotFound(id))));
            return out;
        }
    }

    private static final class FakeStore implements OrderResultStore {
        private final List<ProcessingResult> saved = new ArrayList<>();
        private StoreVerdict precheck = StoreVerdict.accepted();
        private StoreVerdict onSave = StoreVerdict.accepted();
        private int prechecks;

        ProcessingResult lastSaved() {
            return saved.getLast();
        }

        @Override
        public StoreVerdict precheck(Order order) {
            prechecks++;
            return precheck;
        }

        @Override
        public StoreVerdict save(ProcessingResult result) {
            if (onSave.kind() == StoreVerdict.Kind.ACCEPTED) {
                saved.add(result);
            }
            return onSave;
        }
    }

    private static final class RecordingMetrics implements ProcessingMetrics {
        private final List<OrderStatus> processed = new ArrayList<>();
        private final List<DuplicateType> duplicates = new ArrayList<>();

        @Override
        public void processed(OrderStatus status, Duration elapsed) {
            processed.add(status);
        }

        @Override
        public void duplicate(DuplicateType type) {
            duplicates.add(type);
        }

        @Override
        public void deadLettered(ErrorCategory category) {
        }

        @Override
        public void externalRetry(String dependency) {
        }
    }
}
