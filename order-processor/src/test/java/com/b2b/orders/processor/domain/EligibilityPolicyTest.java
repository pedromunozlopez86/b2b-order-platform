package com.b2b.orders.processor.domain;

import static com.b2b.orders.processor.domain.Fixtures.item;
import static com.b2b.orders.processor.domain.Fixtures.order;
import static com.b2b.orders.processor.domain.Fixtures.product;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.processor.domain.model.Client;
import com.b2b.orders.processor.domain.model.ClientStatus;
import com.b2b.orders.processor.domain.model.Market;
import com.b2b.orders.processor.domain.model.Order;
import com.b2b.orders.processor.domain.model.Product;
import com.b2b.orders.processor.domain.model.ProductStatus;
import com.b2b.orders.processor.domain.model.RejectionCode;
import com.b2b.orders.processor.domain.model.Segment;
import com.b2b.orders.processor.domain.model.TaxCategory;
import com.b2b.orders.processor.domain.model.TaxRegime;
import com.b2b.orders.processor.domain.policy.EligibilityPolicy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class EligibilityPolicyTest {
    private final EligibilityPolicy policy = new EligibilityPolicy();
    private final Order mxOrder = order(Market.MX, item("A", 1, "1"), item("B", 1, "1"), item("C", 1, "1"));

    private static Client client(ClientStatus status, Market market) {
        return new Client("CLI-1", "c", status, Segment.WHOLESALE, TaxRegime.GENERAL, market);
    }

    @Test
    void activeClientOfSameMarketIsEligible() {
        assertThat(policy.checkClient(mxOrder, Optional.of(client(ClientStatus.ACTIVE, Market.MX)))).isEmpty();
    }

    @Test
    void missingClient() {
        assertThat(policy.checkClient(mxOrder, Optional.empty())).get().extracting("code").isEqualTo(RejectionCode.CLIENT_NOT_FOUND);
    }

    @Test
    void blockedClientWinsOverMarketMismatch() {
        assertThat(policy.checkClient(mxOrder, Optional.of(client(ClientStatus.BLOCKED, Market.PE))))
                .get().extracting("code").isEqualTo(RejectionCode.CLIENT_BLOCKED);
    }

    @Test
    void marketMismatch() {
        var rejection = policy.checkClient(mxOrder, Optional.of(client(ClientStatus.ACTIVE, Market.PE))).orElseThrow();
        assertThat(rejection.code()).isEqualTo(RejectionCode.CLIENT_MARKET_MISMATCH);
        assertThat(rejection.message()).contains("PE").contains("MX");
    }

    @Test
    void allActiveProductsAreEligible() {
        Map<String, Optional<Product>> resolved = Map.of("A", Optional.of(product("A", TaxCategory.STANDARD)),
                "B", Optional.of(product("B", TaxCategory.STANDARD)), "C", Optional.of(product("C", TaxCategory.STANDARD)));
        assertThat(policy.checkProducts(mxOrder, resolved)).isEmpty();
    }

    @Test
    void firstIneligibleProductInOrderDefinesCodeAndMessageListsAll() {
        Map<String, Optional<Product>> resolved = new LinkedHashMap<>();
        resolved.put("C", Optional.empty());
        resolved.put("B", Optional.of(new Product("B", "b", "s", ProductStatus.DISCONTINUED, TaxCategory.STANDARD)));
        resolved.put("A", Optional.of(product("A", TaxCategory.STANDARD)));
        var rejection = policy.checkProducts(mxOrder, resolved).orElseThrow();
        assertThat(rejection.code()).isEqualTo(RejectionCode.PRODUCT_DISCONTINUED);
        assertThat(rejection.message()).contains("B is DISCONTINUED").contains("C not found");
    }

    @Test
    void definitiveRejectionDoesNotDependOnUnresolvedProducts() {
        // B no tuvo respuesta (fallo transitorio): no está en el mapa. A no existe => rechazo definitivo igual.
        var rejection = policy.checkProducts(mxOrder, Map.of("A", Optional.empty(), "C", Optional.of(product("C", TaxCategory.EXEMPT))));
        assertThat(rejection).get().extracting("code").isEqualTo(RejectionCode.PRODUCT_NOT_FOUND);
        assertThat(policy.checkProducts(mxOrder, Map.of("A", Optional.of(product("A", TaxCategory.EXEMPT))))).isEmpty();
    }

}
