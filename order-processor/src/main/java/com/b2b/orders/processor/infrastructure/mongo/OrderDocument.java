package com.b2b.orders.processor.infrastructure.mongo;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

/** Modelo de persistencia (separado del dominio). Importes como Decimal128: nunca double. */
@Document(OrderDocument.COLLECTION)
public record OrderDocument(
        @Id String orderId,
        long eventVersion,
        String sourceEventId,
        String status,
        String market,
        String currency,
        String channel,
        String clientId,
        ClientSnapshot client,
        List<ItemDoc> items,
        List<LineDoc> lines,
        TotalsDoc totals,
        ReasonDoc reason,
        FailureDoc failure,
        String outboundEventId,
        Instant occurredAt,
        Instant processedAt) {

    public static final String COLLECTION = "orders";

    public record ClientSnapshot(String clientId, String name, String status, String segment, String taxRegime,
            String market) {
    }

    public record ItemDoc(String productId, int quantity, @Field(targetType = FieldType.DECIMAL128) BigDecimal unitPrice) {
    }

    public record LineDoc(
            String productId,
            String name,
            String sku,
            String taxCategory,
            int quantity,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal unitPrice,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal discountRate,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal taxRate,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal grossSubtotal,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal discount,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal netSubtotal,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal taxAmount,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal lineTotal) {
    }

    public record TotalsDoc(
            @Field(targetType = FieldType.DECIMAL128) BigDecimal grossSubtotal,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal discount,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal netSubtotal,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal tax,
            @Field(targetType = FieldType.DECIMAL128) BigDecimal grandTotal) {
    }

    public record ReasonDoc(String code, String message) {
    }

    public record FailureDoc(String dependency, String kind, int attempts, String message) {
    }
}
