package com.b2b.orders.processor.application.port.out;

/** Qué dice el estado persistido sobre un evento entrante. */
public record StoreVerdict(Kind kind, String existingEventId, Long existingVersion) {

    public enum Kind {
        /** precheck: se puede procesar; save: quedó persistido. */
        ACCEPTED,
        /** el mismo eventId ya produjo su efecto. */
        DUPLICATE,
        /** ya hay una versión mayor del pedido. */
        STALE,
        /** misma versión aplicada por otro eventId. */
        CONFLICT
    }

    public static StoreVerdict accepted() {
        return new StoreVerdict(Kind.ACCEPTED, null, null);
    }

    public static StoreVerdict of(Kind kind, String existingEventId, Long existingVersion) {
        return new StoreVerdict(kind, existingEventId, existingVersion);
    }
}
