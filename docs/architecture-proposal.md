# Propuesta de arquitectura — Plataforma confiable de pedidos B2B

> Documento escrito **antes** de implementar. Las desviaciones posteriores se registran en [`implementation-notes.md`](implementation-notes.md).
> Decisiones estructurales: [ADR 001](adr/001-worker-concurrency-model.md) (concurrencia) y [ADR 002](adr/002-persistence-publication-consistency.md) (consistencia).

---

## 1. Entendimiento del problema

Distribuidores de MX, CO y PE envían pedidos que llegan como eventos `orders.created.v1`. `order-processor` debe transformar cada evento en **exactamente un efecto de negocio**: un pedido `APPROVED` o `REJECTED`, persistido y anunciado en `orders.processed.v1`. Si no puede decidir, debe dejar un `TECHNICAL_FAILURE` trazable y enviar el mensaje a `orders.processing.dlt`.

Lo difícil no es calcular un total, sino garantizarlo **bajo condiciones adversas**:

| Condición adversa | Consecuencia si no se diseña |
|---|---|
| Kafka entrega *at-least-once* (rebalanceos, reintentos, redrive) | Doble aprobación o doble evento de salida |
| Productores con bugs (mismo `orderId`/versión, distinto `eventId`) | Sobrescritura silenciosa de un resultado válido |
| Eventos fuera de orden | Un estado viejo pisa uno nuevo |
| APIs internas lentas o con fallos | Partición bloqueada, *retry storm*, rechazos falsos |
| Caída entre "guardar" y "publicar" | Pedido persistido sin evento o evento sin pedido |

`products-api` (Go) y `clients-api` (NestJS) son servicios pequeños de lectura. Su valor en la prueba está en el **contrato** (forma, errores y semántica de reintento), no en su almacenamiento.

## 2. Supuestos

| # | Supuesto | Impacto / mitigación |
|---|---|---|
| S1 | `eventVersion` es **obligatoria** (entero ≥ 1), aunque el enunciado no la liste entre los campos mínimos. | La idempotencia por versión depende de ella. Un evento sin versión va a la DLT como `VALIDATION_ERROR`. Es una decisión explícita del Tech Lead que se acuerda con el equipo productor (ver §8). |
| S2 | `eventVersion` es **por pedido** y monótona: v2 reemplaza el resultado de v1. | Habilita la regla de "obsoleto". |
| S3 | La clave del mensaje es `orderId`. | Hay orden por pedido dentro de una partición. La idempotencia **no** depende de esto (también protege si la clave falta). |
| S4 | `SIMPLIFIED` tributa igual que `GENERAL`; solo `EXEMPT` modifica la tasa. | Así lo dice el enunciado; si cambia, el cambio queda en `TaxPolicy`. |
| S5 | El precio viene en el evento (`unitPrice`); `products-api` no entrega precio. | No se recalcula ni se valida el precio contra un catálogo. |
| S6 | Un producto se consulta **por mercado**: si no existe en ese mercado, se trata como inexistente (404). | El rechazo es `PRODUCT_NOT_FOUND`. |
| S7 | En `orders.processed.v1`, `eventVersion` **copia** la versión del evento de entrada; la versión del **esquema** la da el sufijo del tópico (`.v1`). | Los consumidores pueden descartar eventos obsoletos con la misma regla. |
| S8 | `reason` en la salida es `null` o `{ "code", "message" }`; `totals` es `null` cuando el pedido es `REJECTED`. | Compatible con el ejemplo (`reason: null`). Queda documentado en el JSON Schema. |
| S9 | `occurredAt` y `channel` son opcionales; si `occurredAt` viene, debe ser ISO-8601. | — |
| S10 | Kafka se crea con 3 particiones (local); `orders.processing.dlt` se particiona por clave. | El paralelismo local es 3. |

## 3. Responsabilidades y límites

| Componente | Responsable de | **No** es responsable de |
|---|---|---|
| `order-processor` | Validar el contrato de entrada, orquestar el enriquecimiento, aplicar las reglas (elegibilidad, descuento, impuestos), idempotencia, persistencia, publicación (outbox) y DLT | Datos maestros de clientes y productos |
| `clients-api` | Exponer el maestro de clientes (`status`, `segment`, `taxRegime`, `market`) con un contrato estable | Decidir si un pedido se aprueba |
| `products-api` | Exponer el catálogo por mercado (`status`, `taxCategory`) | Precios, impuestos o descuentos |
| Kafka | Transporte durable y orden por clave | Exactly-once de punta a punta (no lo da entre sistemas) |
| MongoDB | Fuente de verdad del resultado, inbox de idempotencia y outbox | — |

**Regla de dominio:** las tasas de impuesto y el descuento pertenecen a `order-processor` (son reglas del pedido, no del producto). Las APIs exponen **atributos** (`taxCategory`, `segment`), nunca **decisiones**.

## 4. Capas, puertos y adaptadores (`order-processor`)

```mermaid
flowchart LR
  subgraph Infra["infrastructure (Spring)"]
    KL[Kafka listener<br/>OrderCreatedListener]
    DLT[DeadLetterPublishingRecoverer<br/>+ headers de metadata]
    CA[ClientsApiAdapter<br/>RestClient + retry]
    PA[ProductsApiAdapter<br/>fan-out en virtual threads]
    MS[MongoOrderResultStore<br/>transacción inbox+orders+outbox]
    OR[OutboxRelay<br/>@Scheduled + lease]
    MM[MicrometerProcessingMetrics]
  end
  subgraph App["application (Java puro)"]
    UC[OrderProcessingService<br/>implementa ProcessOrderUseCase]
    P1[[ClientCatalog]]
    P2[[ProductCatalog]]
    P3[[OrderResultStore]]
    P4[[OutboxDispatcher]]
    P5[[ProcessingMetrics]]
  end
  subgraph Dom["domain (Java puro)"]
    V[OrderValidator]
    E[EligibilityPolicy]
    PR[OrderPricingService<br/>TaxPolicy · DiscountPolicy · Money]
  end
  KL --> UC --> V & E & PR
  UC --> P1 & P2 & P3 & P4 & P5
  CA -.implements.-> P1
  PA -.implements.-> P2
  MS -.implements.-> P3
  OR -.implements.-> P4
  MM -.implements.-> P5
  KL -- excepción clasificada --> DLT
```

- **domain**: entidades y *value objects* (`Order`, `Client`, `Product`, `PricedLine`, `OrderTotals`, `Market` con monedas y tasas), políticas puras y `OrderValidator`. No importa Spring, Kafka, Mongo, Jackson ni `java.net`. Lo verifica **ArchUnit**.
- **application**: caso de uso y puertos. Tampoco depende de Spring; se cablea con `@Bean` en `infrastructure.config`.
- **infrastructure**: DTOs externos (JSON de Kafka, respuestas HTTP, documentos de Mongo), mapeadores y configuración externalizada (`@ConfigurationProperties`).
- Hay tres modelos separados a propósito: **externo** (DTO), **dominio** y **persistencia** (`OrderDocument`). Un cambio de contrato no se filtra al dominio.

## 5. Flujos

### 5.1 Flujo principal

```mermaid
sequenceDiagram
  autonumber
  participant K as Kafka orders.created.v1
  participant L as Listener (virtual thread)
  participant UC as OrderProcessingService
  participant C as clients-api
  participant P as products-api
  participant M as MongoDB
  participant R as Outbox relay
  participant O as Kafka orders.processed.v1
  K->>L: record (key=orderId, bytes)
  L->>L: parse JSON + MDC(orderId, eventId)
  L->>UC: process(UnvalidatedOrder)
  UC->>UC: OrderValidator (contrato + invariantes)
  UC->>M: precheck (inbox / versión), solo optimización
  UC->>C: GET /clients/{id} (timeout + retry)
  alt cliente inexistente / BLOCKED / otro mercado
    UC->>UC: REJECTED (no se consultan productos)
  else cliente OK
    par por producto
      UC->>P: GET /products/{id}?market=
    end
    UC->>UC: Eligibility + Pricing (BigDecimal HALF_UP)
  end
  UC->>M: TX { insert inbox · upsert condicional order · insert outbox }
  UC->>R: dispatch(outboxId) inline (best effort)
  R->>O: send (acks=all, idempotente) y marca PUBLISHED
  L->>K: commit offset (AckMode.RECORD)
```

### 5.2 Flujos alternativos

| Situación | Resultado | Offset |
|---|---|---|
| JSON inválido o contrato violado | DLT `VALIDATION_ERROR`, sin persistir | commit tras publicar en la DLT |
| Regla de negocio incumplida / 404 | `REJECTED` + evento de salida | commit |
| Transitorio agotado (429/5xx/timeout × 3) | `TECHNICAL_FAILURE` persistido + DLT `EXTERNAL_TRANSIENT` | commit tras publicar en la DLT |
| Error definitivo externo (400/401/403/422, cuerpo inválido) | `TECHNICAL_FAILURE` + DLT `EXTERNAL_PERMANENT` | commit tras publicar en la DLT |
| Mismo `eventId` | no-op, métrica `duplicates{type=EVENT_ID}` | commit |
| Misma versión con otro `eventId` | DLT `VERSION_CONFLICT`; el resultado previo queda intacto | commit tras publicar en la DLT |
| Versión menor que la persistida | no-op, métrica `duplicates{type=STALE}` | commit |
| Mongo no disponible | reintento del error handler (backoff) → DLT `PERSISTENCE_ERROR` | sin commit mientras reintenta |
| Kafka no disponible al publicar la salida | el outbox queda `PENDING`; lo reintenta el relay | commit (el estado ya es durable) |
| La DLT tampoco está disponible | sin commit → reentrega (el procesamiento es idempotente) | sin commit |

### 5.3 Respuesta parcial e interrupción
- Un **404 de cualquier producto** es definitivo: el pedido se rechaza aunque otro producto haya fallado transitoriamente (ya se sabe que no puede aprobarse).
- Si hay fallos transitorios agotados y ningún motivo definitivo de rechazo → `TECHNICAL_FAILURE`.
- Si el proceso muere a mitad de camino (antes del commit de Mongo), no queda nada persistido y el offset no se confirmó, así que Kafka reentrega. Si muere **después** del commit de Mongo y antes de publicar, el outbox `PENDING` lo publica el relay. Si muere después de publicar y antes del commit del offset, se reentrega, el inbox lo detecta como duplicado y no hay un segundo efecto.

## 6. Idempotencia y concurrencia

**Principio:** `exists` seguido de `save` no es atómico. Las garantías salen de **índices únicos + escrituras condicionales dentro de una transacción**. Las lecturas previas son solo una optimización para no llamar a las APIs.

| Colección | Clave | Garantía |
|---|---|---|
| `processed_events` (inbox) | `_id = eventId` (único) | Un mismo `eventId` produce como máximo un efecto |
| `orders` | `_id = orderId` (único) + filtro condicional por `eventVersion` | Una versión vigente por pedido; nunca retrocede |
| `outbox` | `_id = outEventId`; índice `{status, nextAttemptAt}` | Un evento de salida por efecto |

Transacción (reintentada ante `TransientTransactionError`/`WriteConflict`, máximo 3 veces):

```text
1. insert processed_events {_id: eventId}                      → E11000 ⇒ DUPLICATE
2. findAndReplace orders (upsert) con filtro:
     { _id: orderId, $or: [ {eventVersion: {$lt: v}},
                            {eventVersion: v, sourceEventId: eventId, status: "TECHNICAL_FAILURE"} ] }
                                                               → E11000 ⇒ se aborta y se lee la orden:
                                                                   versión > v           ⇒ STALE
                                                                   versión = v, otro id  ⇒ VERSION_CONFLICT
3. insert outbox (solo APPROVED/REJECTED)
4. commit
```

| Escenario | Cómo se resuelve | Demostración |
|---|---|---|
| 1. Mismo `eventId` repetido (incluso concurrente) | Índice único del inbox; dos transacciones concurrentes → `WriteConflict` → reintento → E11000 | Test de N hilos: 1 orden, 1 outbox |
| 2. Mismo `orderId` + misma versión, distinto `eventId` | El filtro no coincide → el upsert intenta insertar `_id` existente → E11000 → `VERSION_CONFLICT` → DLT | Test de integración + concurrente |
| 3. Versión menor después de una mayor | El filtro `$lt` no coincide → E11000 → `STALE` → se ignora | Test de integración |

- `TECHNICAL_FAILURE` **no** escribe en el inbox: así un redrive del mismo evento puede completar el pedido. El filtro permite que **ese mismo** `eventId` sobrescriba su propio fallo técnico.
- El inbox tiene un TTL (30 días > retención de Kafka). Si un duplicado llega después del TTL, el filtro de versión de `orders` sigue protegiendo (defensa en profundidad).
- **Commit de offsets:** `enable.auto.commit=false`, `AckMode.RECORD`. El offset se confirma solo cuando el registro terminó en un estado **durable** (Mongo) o fue publicado en la DLT. *At-least-once* hacia adentro e idempotencia en el efecto equivalen a *effectively-once*.
- **Concurrencia intra-pedido:** la clave `orderId` serializa los eventos de un pedido en una partición; aun así, el diseño **no** depende de eso (redrive desde la DLT, productores sin clave o rebalanceos).

## 7. Consistencia MongoDB ↔ Kafka

Patrón **Transactional Outbox** con transacción multi-documento (Mongo como replica set de un nodo). Detalle y alternativas en [ADR 002](adr/002-persistence-publication-consistency.md).

| Riesgo | Mitigación |
|---|---|
| Pedido persistido sin evento | El evento se escribe en `outbox` **en la misma transacción**; el relay garantiza la publicación eventual |
| Evento publicado sin pedido | Nunca se publica algo que no esté en el outbox comprometido |
| Más de un efecto de negocio | Inbox + filtro de versión; el `eventId` de salida es estable (se genera una vez y se guarda), así que un reenvío produce el **mismo** evento y el consumidor deduplica por `eventId` |

Garantía resultante: **at-least-once** en `orders.processed.v1` con identidad estable. El orden por pedido se mantiene con la clave `orderId` y, como respaldo, con la `eventVersion` copiada.

## 8. Evolución y ownership de contratos

| Contrato | Owner | Artefacto | Consumidores |
|---|---|---|---|
| `orders.created.v1` | Equipo de captura de pedidos (productor) | `contracts/events/orders.created.v1.schema.json` | order-processor |
| `orders.processed.v1` | Equipo order-processor | `contracts/events/orders.processed.v1.schema.json` | facturación, notificaciones, apps |
| `orders.processing.dlt` | Equipo order-processor | `contracts/events/dlt-headers.md` | soporte / operación |
| `GET /clients/{id}` | Equipo clientes | `contracts/openapi/clients-api.yaml` | order-processor |
| `GET /products/{id}` | Equipo catálogo | `contracts/openapi/products-api.yaml` | order-processor |

**Reglas:**
1. **Cambios aditivos** (campo opcional nuevo, valor de enum nuevo **solo** si el consumidor tolera valores desconocidos) → misma versión. Los consumidores ignoran campos desconocidos (*tolerant reader*).
2. **Breaking changes** (renombrar, cambiar tipos, volver obligatorio un campo, cambiar semántica) → **tópico nuevo `.v2`** / ruta `/v2`. Se publica en paralelo (*dual-write*) durante una ventana de migración acordada y se retira la v1 con fecha.
3. **Validación en CI:** cada PR que toca `contracts/` corre (a) un diff de compatibilidad (`oasdiff breaking` para OpenAPI y una comparación de JSON Schema) y (b) los tests que validan los ejemplos y las respuestas reales contra el esquema. *Consumer-driven contracts* (Pact) como evolución.
4. **Coordinación cross-team:** los cambios a un contrato se hacen por PR con **CODEOWNERS** del owner y aprobación obligatoria de al menos un consumidor; se anuncian con un RFC corto si son breaking.
5. **Límites de dominio:** un consumidor **nunca** pide al owner lógica que le pertenece (p. ej. "devuelve el precio con impuesto" desde `products-api`).

## 9. Riesgos

| Riesgo | Prob. | Impacto | Mitigación |
|---|---|---|---|
| *Retry storm* sobre las APIs ante una caída | Media | Alto | Reintentos acotados (3), backoff exponencial con jitter, respeto de `Retry-After`, retry en **una sola capa** (adaptador) |
| Partición bloqueada por un mensaje problemático (*poison pill*) | Media | Alto | Bytes crudos + parseo controlado → DLT; los errores no reintentables nunca se reintentan |
| Replica set mal configurado en local | Media | Medio | Healthcheck que hace `rs.initiate` idempotente; Testcontainers ya levanta Mongo como replica set |
| Relay duplicando publicaciones con varias instancias | Baja | Medio | Lease atómico (`findAndModify` sobre `lockedUntil`); el consumidor deduplica por `eventId` |
| Pinning de virtual threads (`synchronized` en clientes) | Baja | Bajo | Volumen bajo; Java 24+ (JEP 491) lo elimina; la concurrencia del listener es acotada |
| `max.poll.interval.ms` excedido por reintentos | Baja | Medio | Peor caso calculado (~15 s) ≪ 300 s |
| Datos sensibles en logs o DLT | Media | Alto | Se loguean solo IDs; la causa en la DLT va resumida y sin el payload; sin stacktrace en los headers |

## 10. Estrategia de pruebas

| Nivel | Qué prueba | Herramienta |
|---|---|---|
| Dominio | Cálculo (ejemplo oficial = `2100.11`), HALF_UP en `.005`, 19 vs. 20 unidades, RETAIL, EXEMPT por régimen y por categoría, tasas 3×3, todas las razones de rechazo, todas las validaciones | JUnit 5 + AssertJ (parametrizados) |
| Arquitectura | El dominio y la aplicación no dependen de frameworks | ArchUnit |
| Aplicación | Orquestación, respuesta parcial, ramas de idempotencia | JUnit + fakes de los puertos |
| Adaptadores HTTP | 404, 429 con `Retry-After`, 503 → éxito, timeout, máximo de intentos, 400 definitivo | WireMock |
| Persistencia | Duplicado / conflicto / obsoleto, **concurrentes** (N hilos) | Testcontainers MongoDB (replica set) |
| Integración end-to-end | Kafka → worker → Mongo → Kafka/DLT, relay del outbox | Testcontainers Kafka (KRaft) + MongoDB + WireMock |
| products-api | Repositorio, validación, handler, simulación, cancelación de contexto | `go test -race` + `httptest` |
| clients-api | Service, repository, filtro de errores, endpoint | Jest + Supertest |
| Contratos | Los ejemplos y las salidas cumplen el JSON Schema | Validador JSON Schema en los tests de Java |
| Demo | Flujo completo con Docker Compose + simulación de fallos | `scripts/` + colección Postman |

## 11. Decisiones descartadas

| Alternativa | Motivo del descarte |
|---|---|
| **WebFlux / Reactor** | Complejidad accidental (stack traces, MDC, testing) sin un beneficio real para el volumen; los virtual threads dan la misma escalabilidad de I/O con código imperativo |
| `StructuredTaskScope` | Es *preview* en Java 21; se usa `newVirtualThreadPerTaskExecutor()` |
| **Outbox embebido en el documento del pedido** (sin transacción) | Es más simple y evita el replica set, pero publica solo el último estado (si llega la v2 antes de publicar la v1, la v1 se pierde) y mezcla dos responsabilidades en un documento. Se prefirió el patrón canónico |
| Transacciones de Kafka | No abarcan MongoDB; la doble escritura sigue sin resolverse |
| Publicar primero y persistir después | Puede dejar un evento publicado sin pedido |
| Ignorar silenciosamente el conflicto de versión | Oculta un bug del productor; se prefirió evidencia durable en la DLT |
| Asumir `eventVersion = 1` si falta | Es ambiguo para las actualizaciones; se prefirió el contrato estricto |
| Resilience4j / spring-retry | Para 3 reintentos con backoff, ~40 líneas propias y testeadas son más transparentes; Resilience4j es la evolución natural si se agrega un circuit breaker |
| Gin/Echo en Go | Un solo endpoint; `net/http` con los patrones de Go 1.22 basta, sin dependencias |
| Redis / caché de productos / Schema Registry | Fuera del alcance obligatorio; quedan anotados como evolución |
| Retry en dos capas (adaptador + error handler) | Multiplica los intentos (3×3); los errores HTTP se reintentan solo en el adaptador |

## 12. Plan incremental

| Paso | Entregable | Criterio de salida |
|---|---|---|
| 1 | Esta propuesta + ADRs + contratos | Revisado antes del código |
| 2 | `products-api` | `go test -race ./...` en verde, Dockerfile |
| 3 | `clients-api` | `npm test` y `npm run test:e2e` en verde, Dockerfile |
| 4 | `docker-compose` + scripts | Kafka, Mongo (rs0) y las APIs saludables |
| 5 | Dominio de `order-processor` | Tests de dominio + ArchUnit en verde |
| 6 | Caso de uso + adaptadores HTTP | Tests de aplicación + WireMock |
| 7 | Mongo (transacción, índices) + Kafka (listener, DLT, relay) + métricas | Tests de persistencia concurrentes |
| 8 | Integración con Testcontainers + demo end-to-end en Compose | `./mvnw verify` en verde; escenarios demostrables |
| 9 | Colección Postman + README (uso de IA) | Instrucciones reproducibles |
| 10 | `implementation-notes` + `technical-leadership` | Documentación completa |

---

## Anexo A — Clasificación de errores

| Categoría | Ejemplos | ¿Reintenta? | Estado del pedido | DLT |
|---|---|---|---|---|
| `VALIDATION_ERROR` | JSON inválido, campo faltante, moneda ≠ mercado, `productId` repetido | No | no se persiste | Sí |
| `BUSINESS_REJECTION` | cliente `BLOCKED`, mercado distinto, producto `DISCONTINUED` | No | `REJECTED` | No |
| `RESOURCE_NOT_FOUND` | 404 de cliente o producto | No | `REJECTED` (`CLIENT_NOT_FOUND` / `PRODUCT_NOT_FOUND`) | No |
| `EXTERNAL_TRANSIENT` | 429, 500, 502, 503, 504, timeout, conexión rechazada | Sí: 3 intentos, backoff 200 ms ×2 + jitter (máx. 2 s), `Retry-After` con tope | `TECHNICAL_FAILURE` al agotarse | Sí |
| `EXTERNAL_PERMANENT` | 400, 401, 403, 422, cuerpo o enum desconocido | No | `TECHNICAL_FAILURE` | Sí |
| `VERSION_CONFLICT` | misma versión, distinto `eventId` | No | intacto | Sí |
| `PERSISTENCE_ERROR` | Mongo no disponible | Sí (error handler: 3 intentos, 1 s ×2) | — | Sí, al agotarse |
| `PUBLICATION_ERROR` | Kafka no disponible al publicar la salida | Sí (relay con backoff, sin límite, alerta por antigüedad) | ya persistido | No |
| `UNEXPECTED_ERROR` | bug | No | — | Sí |

**Timeouts HTTP:** conexión 1 s, lectura 2 s. Peor caso por dependencia ≈ 3 × 2 s + 0,6 s de backoff ≈ 6,6 s; cliente y productos (en paralelo) ≈ 13 s ≪ `max.poll.interval.ms` (300 s).

## Anexo B — Observabilidad y runbook

**Logs** estructurados (ECS JSON) con `orderId`, `eventId` y `eventVersion` en el MDC, propagados a los virtual threads del fan-out. Se emite un log por transición: `ORDER_RECEIVED`, `ORDER_VALIDATED`, `CLIENT_RESOLVED`, `PRODUCTS_RESOLVED`, `ORDER_DECIDED`, `ORDER_PERSISTED`, `ORDER_PUBLISHED`, `ORDER_DUPLICATE`, `ORDER_STALE`, `ORDER_VERSION_CONFLICT`, `ORDER_TECHNICAL_FAILURE`, `ORDER_DEAD_LETTERED`. Las APIs propagan `X-Correlation-Id` (= `eventId`).

**Métricas** (Micrometer → `/actuator/prometheus`):
`orders_processed_total{status}`, `orders_duplicates_total{type=EVENT_ID|STALE}`, `orders_dead_lettered_total{category}`, `orders_external_retries_total{dependency}`, `orders_processing_seconds{outcome}` (histograma), `outbox_pending` (gauge) y `outbox_oldest_pending_seconds` (gauge, base de la alerta de publicación atascada).

**Runbook: "envié el pedido y no aparece ni aprobado ni rechazado"**
1. **¿Llegó a Kafka?** Buscar por la clave `orderId` en `orders.created.v1` (se conoce la partición por el hash de la clave): `kcat -C -t orders.created.v1 -f '%k %o %s\n' | grep ORD-...`. Si no está, el problema es del productor.
2. **¿El consumidor está atrasado?** `kafka-consumer-groups --describe --group order-processor`: un lag creciente en esa partición indica un consumidor detenido o lento.
3. **¿Está en la DLT?** Buscar en `orders.processing.dlt` por el header `x-order-id`; la categoría y la causa dicen qué pasó (`VALIDATION_ERROR` ⇒ volver al productor; `EXTERNAL_TRANSIENT` ⇒ hacer redrive cuando la API se recupere).
4. **¿Qué dice Mongo?** `db.orders.findOne({_id: "ORD-..."})`: si está en `TECHNICAL_FAILURE`, ver `reason`. `db.processed_events.find({orderId: ...})` muestra los eventos que se aplicaron.
5. **¿Persistido pero no publicado?** `db.outbox.find({aggregateId: "ORD-...", status: "PENDING"})`: revisar `attempts` y `lastError`, y la alerta `outbox_oldest_pending_seconds`.
6. **¿Lo descartamos como obsoleto o duplicado?** Logs filtrados por `orderId` con `ORDER_STALE` / `ORDER_DUPLICATE` / `ORDER_VERSION_CONFLICT`.
7. **Cerrar el ciclo:** documentar la causa raíz, hacer redrive desde la DLT (copiar el value y la key al tópico de origen; es seguro por la idempotencia) y, si aplica, agregar una alerta o test que lo hubiera detectado.
