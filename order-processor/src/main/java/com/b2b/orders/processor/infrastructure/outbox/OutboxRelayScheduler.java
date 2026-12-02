package com.b2b.orders.processor.infrastructure.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Camino de recuperación del outbox: publica lo que el dispatch inline no pudo (o lo que quedó de un crash). */
public final class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxPublisher publisher;

    public OutboxRelayScheduler(OutboxPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(fixedDelayString = "${processor.outbox.relay-interval}",
            initialDelayString = "${processor.outbox.relay-interval}")
    public void relay() {
        try {
            int published = publisher.relayPending();
            if (published > 0) {
                log.atInfo().addKeyValue("transition", "OUTBOX_RELAYED").log("OUTBOX_RELAYED published={}", published);
            }
        } catch (RuntimeException e) {
            log.atWarn().addKeyValue("transition", "OUTBOX_RELAY_FAILED").log("OUTBOX_RELAY_FAILED cause={}", e.toString());
        }
    }
}
