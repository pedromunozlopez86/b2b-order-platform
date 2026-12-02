package com.b2b.orders.processor.application.service;

import com.b2b.orders.processor.application.error.ExternalDependencyException;
import com.b2b.orders.processor.application.error.TechnicalFailureException;
import com.b2b.orders.processor.application.error.VersionConflictException;
import com.b2b.orders.processor.application.model.FailureDetail;
import com.b2b.orders.processor.application.model.OrderProcessedEvent;
import com.b2b.orders.processor.application.model.ProcessingOutcome;
import com.b2b.orders.processor.application.model.ProcessingResult;
import com.b2b.orders.processor.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.processor.application.port.out.ClientCatalog;
import com.b2b.orders.processor.application.port.out.IdGenerator;
import com.b2b.orders.processor.application.port.out.OrderResultStore;
import com.b2b.orders.processor.application.port.out.OutboxDispatcher;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.application.port.out.ProcessingMetrics.DuplicateType;
import com.b2b.orders.processor.application.port.out.ProductCatalog;
import com.b2b.orders.processor.application.port.out.ProductLookup;
import com.b2b.orders.processor.application.port.out.StoreVerdict;
import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.OrderStatus;
import com.b2b.orders.processor.domain.model.Product;
import com.b2b.orders.processor.domain.model.Rejection;
import com.b2b.orders.processor.domain.policy.EligibilityPolicy;
import com.b2b.orders.processor.domain.pricing.OrderPricingService;
import com.b2b.orders.processor.domain.pricing.PricedOrder;
import com.b2b.orders.processor.domain.validation.OrderValidator;
import com.b2b.orders.processor.domain.validation.UnvalidatedOrder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Orquesta validar → enriquecer → decidir → persistir → publicar. No conoce Kafka, HTTP ni MongoDB:
 * todo pasa por puertos. Emite un log por transición (Anexo B de la propuesta).
 */
public final class OrderProcessingService implements ProcessOrderUseCase {

    private static final Logger log = LoggerFactory.getLogger(OrderProcessingService.class);

    private final OrderValidator validator;
    private final EligibilityPolicy eligibility;
    private final OrderPricingService pricing;
    private final ClientCatalog clients;
    private final ProductCatalog products;
    private final OrderResultStore store;
    private final OutboxDispatcher outbox;
    private final ProcessingMetrics metrics;
    private final IdGenerator ids;
    private final Clock clock;

    public OrderProcessingService(OrderValidator validator, EligibilityPolicy eligibility, OrderPricingService pricing,
            ClientCatalog clients, ProductCatalog products, OrderResultStore store, OutboxDispatcher outbox,
            ProcessingMetrics metrics, IdGenerator ids, Clock clock) {
        this.validator = Objects.requireNonNull(validator);
        this.eligibility = Objects.requireNonNull(eligibility);
        this.pricing = Objects.requireNonNull(pricing);
        this.clients = Objects.requireNonNull(clients);
        this.products = Objects.requireNonNull(products);
        this.store = Objects.requireNonNull(store);
        this.outbox = Objects.requireNonNull(outbox);
        this.metrics = Objects.requireNonNull(metrics);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public ProcessingOutcome process(UnvalidatedOrder raw) {
        Instant start = clock.instant();
        Order order = validator.validate(raw);
        transition("ORDER_VALIDATED", "items={}", order.items().size());

        Optional<ProcessingOutcome> skipped = handleExisting(order, store.precheck(order));
        if (skipped.isPresent()) {
            return skipped.get();
        }

        ProcessingResult result = decide(order);
        transition("ORDER_DECIDED", "status={} reason={}", result.status(),
                result.rejection() != null ? result.rejection().code() : null);

        StoreVerdict saved = store.save(result);
        Optional<ProcessingOutcome> lostRace = handleExisting(order, saved);
        if (lostRace.isPresent()) {
            return lostRace.get();
        }
        transition("ORDER_PERSISTED", "status={}", result.status());
        metrics.processed(result.status(), Duration.between(start, clock.instant()));

        if (result.status() == OrderStatus.TECHNICAL_FAILURE) {
            transition("ORDER_TECHNICAL_FAILURE", "dependency={} kind={} attempts={}", result.failure().dependency(),
                    result.failure().kind(), result.failure().attempts());
            throw new TechnicalFailureException(result.failure());
        }

        String outboundId = result.outboundEvent().eventId();
        dispatchBestEffort(outboundId);
        return ProcessingOutcome.processed(order.orderId(), result.status(), outboundId);
    }

    private ProcessingResult decide(Order order) {
        Optional<Client> client;
        try {
            client = clients.findById(order.clientId(), order.eventId());
        } catch (ExternalDependencyException e) {
            return ProcessingResult.technicalFailure(order, null, FailureDetail.of(e), clock.instant());
        }
        transition("CLIENT_RESOLVED", "found={}", client.isPresent());

        Optional<Rejection> clientRejection = eligibility.checkClient(order, client);
        if (clientRejection.isPresent()) {
            return rejected(order, client.orElse(null), clientRejection.get());
        }

        Map<String, ProductLookup> lookups = products.findAll(order.productIds(), order.market(), order.eventId());
        Map<String, Optional<Product>> definitive = new LinkedHashMap<>();
        List<ExternalDependencyException> failures = new ArrayList<>();
        for (String productId : order.productIds()) {
            switch (Objects.requireNonNull(lookups.get(productId), "missing lookup for " + productId)) {
                case ProductLookup.Found f -> definitive.put(productId, Optional.of(f.product()));
                case ProductLookup.NotFound n -> definitive.put(productId, Optional.empty());
                case ProductLookup.Failed f -> failures.add(f.error());
            }
        }
        transition("PRODUCTS_RESOLVED", "definitive={} failed={}", definitive.size(), failures.size());

        // Un rechazo definitivo no depende de los productos sin respuesta (propuesta §5.3).
        Optional<Rejection> productRejection = eligibility.checkProducts(order, definitive);
        if (productRejection.isPresent()) {
            return rejected(order, client.get(), productRejection.get());
        }
        if (!failures.isEmpty()) {
            return ProcessingResult.technicalFailure(order, client.get(), FailureDetail.of(worstOf(failures)),
                    clock.instant());
        }

        Map<String, Product> resolved = new LinkedHashMap<>();
        definitive.forEach((id, p) -> resolved.put(id, p.orElseThrow()));
        PricedOrder priced = pricing.price(order, client.get(), resolved);
        Instant now = clock.instant();
        return ProcessingResult.approved(order, client.get(), priced,
                outbound(order, OrderStatus.APPROVED, priced, null, now), now);
    }

    private ProcessingResult rejected(Order order, Client client, Rejection rejection) {
        Instant now = clock.instant();
        return ProcessingResult.rejected(order, client, rejection,
                outbound(order, OrderStatus.REJECTED, null, rejection, now), now);
    }

    private OrderProcessedEvent outbound(Order order, OrderStatus status, PricedOrder priced, Rejection reason,
            Instant now) {
        return new OrderProcessedEvent(ids.newId(), order.eventVersion(), now, order.eventId(), order.orderId(), status,
                order.market(), order.currency(), priced != null ? priced.totals() : null, reason);
    }

    private Optional<ProcessingOutcome> handleExisting(Order order, StoreVerdict verdict) {
        return switch (verdict.kind()) {
            case ACCEPTED -> Optional.empty();
            case DUPLICATE -> {
                metrics.duplicate(DuplicateType.EVENT_ID);
                transition("ORDER_DUPLICATE", "existingEventId={}", verdict.existingEventId());
                yield Optional.of(ProcessingOutcome.ignored(ProcessingOutcome.Type.DUPLICATE, order.orderId()));
            }
            case STALE -> {
                metrics.duplicate(DuplicateType.STALE);
                transition("ORDER_STALE", "incomingVersion={} currentVersion={}", order.eventVersion(),
                        verdict.existingVersion());
                yield Optional.of(ProcessingOutcome.ignored(ProcessingOutcome.Type.STALE, order.orderId()));
            }
            case CONFLICT -> {
                transition("ORDER_VERSION_CONFLICT", "existingEventId={}", verdict.existingEventId());
                throw new VersionConflictException(order.orderId(), order.eventVersion(), verdict.existingEventId(),
                        order.eventId());
            }
        };
    }

    private void dispatchBestEffort(String outboundId) {
        try {
            outbox.dispatch(outboundId);
        } catch (RuntimeException e) {
            // El evento ya es durable en el outbox: el relay lo publicará. No se bloquea el offset.
            log.atWarn().addKeyValue("transition", "ORDER_PUBLISH_DEFERRED").addKeyValue("outboundEventId", outboundId)
                    .log("ORDER_PUBLISH_DEFERRED cause={}", e.toString());
        }
    }

    /** Si algún fallo es permanente, reintentar no sirve hasta corregirlo: se reporta ese. */
    private static ExternalDependencyException worstOf(List<ExternalDependencyException> failures) {
        return failures.stream()
                .max(Comparator.comparing((ExternalDependencyException e) -> e.kind() == ExternalDependencyException.Kind.PERMANENT)
                        .thenComparingInt(ExternalDependencyException::attempts))
                .orElseThrow();
    }


    private static void transition(String name, String template, Object... args) {
        log.atInfo().addKeyValue("transition", name).log(name + " " + template, args);
    }
}
