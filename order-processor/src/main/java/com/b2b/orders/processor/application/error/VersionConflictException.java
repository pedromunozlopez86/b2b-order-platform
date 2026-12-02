package com.b2b.orders.processor.application.error;

/** Misma orderId y eventVersion con otro eventId: bug del productor; el resultado previo queda intacto. */
public final class VersionConflictException extends ProcessingException {

    public VersionConflictException(String orderId, long version, String existingEventId, String incomingEventId) {
        super(ErrorCategory.VERSION_CONFLICT, 1, "order-processor",
                "order %s version %d was already applied by event %s; event %s carries different content"
                        .formatted(orderId, version, existingEventId, incomingEventId), null);
    }
}
