# ADR 002 — Consistencia entre persistencia (MongoDB) y publicación (Kafka)

- **Estado:** Aceptado
- **Fecha:** 2026-12-02
- **Contexto de decisión:** `order-processor`

## Contexto

Por cada pedido decidido hay que **(1) persistir** el resultado en MongoDB y **(2) publicar** `orders.processed.v1`. Son dos sistemas sin una transacción común (*dual write*). El enunciado exige evitar, o explicar explícitamente:

- un pedido persistido sin evento de salida;
- un evento de salida publicado sin pedido persistido;
- más de un efecto de negocio para el mismo pedido.

## Opciones consideradas

| Opción | Pros | Contras |
|---|---|---|
| A. Persistir y luego publicar (sin más) | Trivial | Si se cae entre ambos pasos, el pedido queda **sin evento** para siempre |
| B. Publicar y luego persistir | Trivial | Evento **sin pedido**; los consumidores actúan sobre algo que no existe |
| C. Transacciones de Kafka (`read-process-write`) | *Exactly-once* dentro de Kafka | No incluyen MongoDB; la doble escritura sigue |
| D. **Outbox embebido** en el documento del pedido + relay | Atomicidad de un solo documento; no requiere replica set | Publica solo el **último** estado (si llega la v2 antes de publicar la v1, la v1 nunca se emite); mezcla persistencia de negocio y de mensajería en un documento |
| E. **Colección `outbox` + transacción multi-documento + relay** | Patrón canónico; cada efecto produce su evento; abre la puerta a CDC (Debezium / Change Streams) | Requiere replica set (también en local); overhead de la transacción; hay que reintentar `TransientTransactionError` |
| F. CDC / Change Streams sobre `orders` | Sin código de relay | Infraestructura adicional (conector y offsets de CDC); excesivo para el alcance |

## Decisión

**Opción E: Transactional Outbox con colección dedicada y transacción multi-documento.**

### Escritura (una transacción por evento)

```text
startTransaction (readConcern: snapshot, writeConcern: majority)
  1. insert processed_events {_id: eventId, orderId, eventVersion, outcome, processedAt}
  2. findAndReplace orders (upsert, filtro condicional por eventVersion)  — ver la propuesta, §6
  3. insert outbox {_id: outEventId, aggregateId: orderId, topic, key, payload, status: PENDING,
                    attempts: 0, nextAttemptAt: now, createdAt: now}
commitTransaction   — reintento completo ante TransientTransactionError / UnknownTransactionCommitResult (máx. 3)
```

- El `outEventId` y el `payload` se generan **una sola vez** y quedan persistidos: cada reintento de publicación emite **el mismo evento**.
- `TECHNICAL_FAILURE` persiste solo `orders` (sin inbox ni outbox): no hay evento de salida para fallos técnicos; esos van a la DLT.

### Publicación

1. **Inline (camino rápido):** tras el commit, el mismo hilo intenta publicar ese outbox. Primero lo "reclama" con un lease atómico (`findAndModify {_id, status: PENDING, lockedUntil < now} → lockedUntil = now + 30 s`), luego hace `send().get(5 s)` con `acks=all` + producer idempotente y lo marca `PUBLISHED`. Si falla, se registra (`attempts++`, `nextAttemptAt` con backoff, `lastError`) y **no** se lanza la excepción: el estado ya es durable y el offset se confirma.
2. **Relay (camino de recuperación):** un `@Scheduled` (cada 5 s) toma lotes `PENDING` con `nextAttemptAt <= now`, los reclama con el mismo lease y los publica en orden de `createdAt`. Es seguro con varias instancias gracias al lease.
3. Los documentos `PUBLISHED` expiran por TTL (7 días) para mantener la colección pequeña.

## Consecuencias

| Garantía | Cómo |
|---|---|
| Sin pedido persistido sin evento | Pedido y outbox se comprometen atómicamente; el relay garantiza la publicación eventual |
| Sin evento sin pedido | Solo se publica lo que está en un outbox comprometido |
| Un efecto de negocio por evento | Inbox (`eventId` único) + filtro de versión dentro de la misma transacción |
| Entrega en `orders.processed.v1` | **At-least-once** con `eventId` estable: el consumidor deduplica por `eventId` y descarta eventos obsoletos por `eventVersion` |

- ⚠️ **Ventana de duplicado:** si el proceso muere tras `send` y antes de marcar `PUBLISHED`, el relay reenvía el mismo evento (mismo `eventId`). Está documentado en el contrato de salida.
- ⚠️ **Orden:** dentro de un pedido se publica en orden de `createdAt` mientras haya una sola instancia del relay. Con varias, la `eventVersion` copiada permite al consumidor reordenar o descartar.
- ⚠️ **Operación:** MongoDB debe correr como replica set (en local es un solo nodo, `rs0`). Testcontainers `MongoDBContainer` ya lo hace.
- 📈 **Observabilidad:** gauges `outbox_pending` y `outbox_oldest_pending_seconds`, con alerta si el más antiguo supera 60 s.
- 🔁 **Evolución:** reemplazar el relay por CDC (Change Streams o Debezium) sin tocar el dominio ni el caso de uso: solo cambia el adaptador `OutboxDispatcher`.
