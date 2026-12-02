# b2b-order-platform

Procesamiento asíncrono de pedidos B2B: `order-processor` consume `orders.created.v1`, valida el pedido, consulta clientes y productos, calcula impuestos y descuentos, persiste el resultado en MongoDB de forma idempotente y publica `orders.processed.v1` mediante un outbox transaccional. Lo que no puede procesar va a `orders.processing.dlt` con el mensaje original y metadata.

```
            orders.created.v1                      orders.processed.v1
productor ───────────────────► order-processor ─────────────────────────► consumidores
                                │   │      │  (outbox + relay)
                    GET /clients│   │GET /products        orders.processing.dlt
                                ▼   ▼      └─────────────────────────────► (bytes originales + x-*)
                       clients-api products-api
                        (NestJS)      (Go)        MongoDB rs0: orders · processed_events · outbox
```

| Componente | Stack | Puerto | Rol |
|---|---|---|---|
| `order-processor/` | Java 21, Spring Boot 3.5, Spring Kafka, Spring Data MongoDB | 8080 (actuator) | Worker Kafka; dominio puro + puertos/adaptadores |
| `products-api/` | Go 1.22, solo `net/http` | 8081 | Catálogo por mercado |
| `clients-api/` | NestJS 12, TypeScript estricto | 8082 | Clientes |
| Kafka | `apache/kafka` 3.9.1 (KRaft) | 9092 | Tópicos creados por `kafka-init` (3 particiones) |
| MongoDB | 7.0, replica set `rs0` | 27017 | Requerido por las transacciones del outbox |

**Documentación**

- [`docs/architecture-proposal.md`](docs/architecture-proposal.md): propuesta escrita antes del código (flujos, idempotencia, consistencia, riesgos, runbook en el Anexo B).
- [`docs/adr/001-worker-concurrency-model.md`](docs/adr/001-worker-concurrency-model.md) y [`docs/adr/002-persistence-publication-consistency.md`](docs/adr/002-persistence-publication-consistency.md).
- [`docs/implementation-notes.md`](docs/implementation-notes.md): diferencias con la propuesta, deuda y riesgos.
- [`docs/technical-leadership.md`](docs/technical-leadership.md): plan para un equipo de 4 personas.
- [`contracts/`](contracts/README.md): JSON Schema de los eventos, headers de la DLT y OpenAPI de las APIs (fuente de verdad).
- [`AGENTS.md`](AGENTS.md): reglas de implementación que siguieron las personas y el agente de IA.

## Requisitos

- Docker con Compose v2 (probado con OrbStack en macOS). Es lo único necesario para levantar y probar el sistema.
- Para ejecutar los tests fuera de Docker: JDK 21 (el wrapper `./mvnw` descarga Maven), Go ≥ 1.22 y Node 22.

## Ejecutar

```bash
docker compose up -d --build
docker compose ps        # todos healthy; kafka-init termina con exit 0
```

El orden de arranque lo resuelve compose: `kafka-init` crea los tópicos (sin autocreación) y el healthcheck de `mongo` inicia el replica set antes de que arranque `order-processor`. Este último es el owner del esquema y crea las colecciones y los índices al arrancar. `infra/mongo/init.js` replica el mismo modelo para auditarlo o preparar un entorno a mano (`docker compose exec mongo mongosh orders /infra/init.js`). Para apagar y borrar los datos: `docker compose down -v`.

## Publicar eventos de ejemplo

`scripts/publish-event.sh` publica un archivo de `scripts/samples/` (formato `key|value` por línea). Reemplaza `{{RUN}}` por un sufijo único, así la demo se puede repetir sin colisiones de `orderId`.

```bash
scripts/publish-event.sh scripts/samples/01-approved.events
RUN=demo1 scripts/publish-event.sh scripts/samples/04-duplicate.events
for f in scripts/samples/*.events; do RUN=demo2 scripts/publish-event.sh "$f"; done   # los 13
```

| Sample | Escenario | Resultado esperado |
|---|---|---|
| 01 | Ejemplo del enunciado | `APPROVED`, `grandTotal` 2100.11 |
| 02 | Cliente bloqueado | `REJECTED` `CLIENT_BLOCKED`, sin llamar a products-api |
| 03 | PRD-006 descontinuado en MX | `REJECTED` `PRODUCT_DISCONTINUED` |
| 04 | Mismo `eventId` dos veces | Un solo resultado; el segundo cuenta como duplicado |
| 05 | Misma versión, otro `eventId` | El primero gana; el segundo va a la DLT como `VERSION_CONFLICT` |
| 06 | v1 → v2 → v1 tardía | La orden queda en v2; la v1 tardía se descarta como `STALE` |
| 07 | clients-api 503, 503, 200 | Se recupera con retry → `APPROVED` |
| 08 | clients-api siempre 503 | 3 intentos → `TECHNICAL_FAILURE` + DLT `EXTERNAL_TRANSIENT` |
| 09 | products-api no responde | Timeout ×3 → `TECHNICAL_FAILURE` + DLT `EXTERNAL_TRANSIENT` |
| 10 | Un 404 y un 503 en paralelo | `REJECTED` `PRODUCT_NOT_FOUND` (el definitivo gana) |
| 11 | Moneda inválida, sin `eventVersion`, cantidad 0 | DLT `VALIDATION_ERROR` con los bytes originales; no se persiste |
| 12 | Cliente EXEMPT en CO; umbral de descuento en PE | `APPROVED` con impuesto 0 y con descuento |
| 13 | Cliente de PE en pedido de MX | `REJECTED` `CLIENT_MARKET_MISMATCH` |

## Verificar Kafka, MongoDB y métricas

```bash
scripts/consume.sh orders.processed.v1 demo2        # resultados (key, headers y JSON), filtrados por RUN
scripts/consume.sh orders.processing.dlt demo2      # DLT: headers x-error-category, x-attempts, x-order-id...
scripts/mongo-query.sh ORD-MX-demo2-001             # orden + inbox (processed_events) + outbox
scripts/mongo-query.sh                              # conteos por estado
curl -s localhost:8080/actuator/prometheus | grep -E '^(orders_|outbox_)'
docker compose logs order-processor | grep ORD-MX-demo2-001   # logs ECS JSON por transición
```

La DLT conserva el value y la key originales. La metadata viaja en headers (`contracts/events/dlt-headers.md`). Para hacer redrive, se vuelve a publicar el mismo value en `orders.created.v1`; es seguro gracias a la idempotencia. El runbook para un pedido "perdido" está en el Anexo B de la propuesta.

**Postman.** `postman/b2b-order-platform.postman_collection.json` y `postman/local.postman_environment.json` cubren los casos felices, los 404, la validación, la simulación de errores y el actuator, con aserciones sobre el contrato de error común:

```bash
postman collection run postman/b2b-order-platform.postman_collection.json -e postman/local.postman_environment.json
# o: npx newman run <colección> -e <environment>
```

## Pruebas

| Servicio | Comando | Qué cubre |
|---|---|---|
| order-processor (unitarias) | `cd order-processor && ./mvnw test` | 79 tests: dominio, caso de uso, adaptadores HTTP (WireMock), clasificación de la DLT y validación de la salida contra el JSON Schema |
| order-processor (integración) | `cd order-processor && ./mvnw verify` | 11 ITs con Testcontainers (Kafka + Mongo reales): aprobado, duplicados, 16 entregas concurrentes del mismo evento, 8 versiones concurrentes, stale, conflicto, transitorio → DLT → redrive, relay del outbox |
| products-api | `cd products-api && go test ./...` | Handlers, repositorio, simulación de fallos y graceful shutdown |
| clients-api | `cd clients-api && npm ci && npm test && npm run test:e2e` | 24 unitarias + 7 e2e (Vitest + Supertest) |

Los ITs necesitan un Docker accesible. **OrbStack** no crea `/var/run/docker.sock`; hay que exportar:

```bash
export DOCKER_HOST=unix://$HOME/.orbstack/run/docker.sock
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

## Configuración

Todo está externalizado. Los valores por defecto sirven para ejecutar en local; compose los sobrescribe con los hostnames internos.

**order-processor** (`application.yml`; se puede sobrescribir con variables de entorno en *relaxed binding*, por ejemplo `PROCESSOR_RETRY_MAXATTEMPTS`):

| Propiedad | Defecto | Descripción |
|---|---|---|
| `spring.kafka.bootstrap-servers` | `localhost:9092` | Kafka (`SPRING_KAFKA_BOOTSTRAP_SERVERS`) |
| `spring.data.mongodb.uri` | `mongodb://localhost:27017/orders?directConnection=true` | Debe ser un replica set (`SPRING_DATA_MONGODB_URI`) |
| `spring.kafka.listener.concurrency` | `3` | Consumidores (= particiones) |
| `processor.clients.base-url` / `processor.products.base-url` | `:8082` / `:8081` | `PROCESSOR_CLIENTS_BASEURL` / `PROCESSOR_PRODUCTS_BASEURL` |
| `processor.*.connect-timeout` / `read-timeout` | `1s` / `2s` | Timeouts HTTP |
| `processor.products.max-parallelism` | `8` | Fan-out de productos por pedido (virtual threads) |
| `processor.retry.max-attempts` | `3` | Intentos HTTP ante errores transitorios |
| `processor.retry.initial-backoff` / `multiplier` / `max-backoff` / `jitter` | `200ms` / `2.0` / `2s` / `0.2` | Backoff exponencial con jitter |
| `processor.retry.max-retry-after` | `2s` | Tope para respetar `Retry-After` |
| `processor.topics.input` / `output` / `dead-letter` | `orders.created.v1` / `orders.processed.v1` / `orders.processing.dlt` | Tópicos |
| `processor.outbox.relay-interval` / `lease` / `publish-timeout` / `batch-size` | `5s` / `30s` / `5s` / `100` | Relay del outbox |

**products-api**: `PORT` (8081), `LOG_LEVEL` (INFO), `FAILURE_SIMULATION_ENABLED` (false), `SIMULATED_TIMEOUT` (5s) y `SHUTDOWN_TIMEOUT` (10s).
**clients-api**: `PORT` (8082), `FAILURE_SIMULATION_ENABLED` (false) y `SIMULATED_TIMEOUT_MS`.

**Simulación de fallos** (activa en compose): el header `X-Simulate-Error: 400|404|429|500|502|503|timeout` o los IDs reservados `<PREFIJO>-ERR-<código|TIMEOUT>` y `<PREFIJO>-FLAKY-503`, que fallan 2 de cada 3 llamadas. Los IDs sirven para provocar fallos desde un evento de Kafka, donde no se controlan los headers.

## Limitaciones conocidas

- **Entrega al menos una vez hacia abajo.** El relay del outbox puede republicar un evento si cae entre el `send` y la marca `PUBLISHED`. Los consumidores deduplican por el header `x-event-id`.
- **Sin redrive automático** de la DLT ni de las órdenes `TECHNICAL_FAILURE`: es manual, aunque seguro gracias a la idempotencia.
- **Sin autenticación ni TLS** entre servicios ni hacia Kafka y Mongo: es un entorno local.
- **Sin Schema Registry**: los contratos se validan en los tests con JSON Schema, no en el broker.
- **Datos semilla en memoria** en las APIs; no tienen persistencia propia.
- Un `Retry-After` mayor que `max-retry-after` no se espera: corta los reintentos de inmediato (`TECHNICAL_FAILURE` + DLT `EXTERNAL_TRANSIENT`) para no bloquear la partición.
- Sin caché de productos ni circuit breaker (ver la evolución propuesta en `docs/implementation-notes.md`).

## Uso de IA

**Herramientas.** GitHub Copilot CLI en modo agente (modelo Claude Opus), guiado por [`AGENTS.md`](AGENTS.md), que fija reglas no negociables: dominio puro, `BigDecimal` con `HALF_UP`, nada de `exists` + `save`, los tres escenarios de idempotencia, DLT con metadata y cero sobreingeniería.

**Para qué.**
- Contrastar alternativas de diseño con sus pros y contras antes de decidir (outbox, conflictos de versión, `eventVersion` obligatoria, formato de la DLT).
- Redactar borradores de la propuesta, los ADRs y los contratos, que después revisé y corregí.
- Generar el andamiaje y los tests de los tres servicios, el compose, los scripts de la demo y la colección de Postman.
- Ejecutar los tests y la verificación e2e, y diagnosticar las fallas.

**Qué verifiqué personalmente.**
- Los cálculos del dominio a mano. Por ejemplo, el `grandTotal` 2100.11 del sample 01 y el umbral exacto de 20 unidades del descuento.
- Que la idempotencia no depende de `exists` + `save`: inbox con `_id = eventId` + `findAndReplace` condicionado a la versión, en una sola transacción. La concurrencia real (16 entregas del mismo evento y 8 versiones en paralelo) está cubierta en los ITs.
- Que la DLT conserva los bytes originales y los headers obligatorios, leyendo el tópico con `consume.sh`.
- Que la salida cumple `orders.processed.v1.schema.json`, decimales incluidos (comparando el JSON crudo, porque `readTree` normaliza los ceros).
- Los 13 samples contra el stack completo de compose y la estabilidad de los ITs (3 corridas seguidas).

**Sugerencias descartadas y por qué.**
- **Outbox embebido en el documento del pedido**, sin transacción. Es más simple, pero publica solo el último estado: si la v2 llega antes de publicar la v1, la v1 se pierde. Se eligió un outbox en colección propia dentro de una transacción.
- **Ignorar en silencio el conflicto de versión** (misma versión con otro `eventId`). Oculta un bug del productor; va a la DLT como `VERSION_CONFLICT`.
- **Asumir `eventVersion = 1` si falta.** Es ambiguo para las actualizaciones; el contrato la exige.
- **`StructuredTaskScope`** para el fan-out: es *preview* en Java 21. Se usa `newVirtualThreadPerTaskExecutor()`.
- **WebFlux** y **Resilience4j**: agregan complejidad sin beneficio para este volumen y para 3 reintentos.
- **`@nestjs/observe`** en clients-api: es una dependencia innecesaria para un servicio de un endpoint.
- **Marcar `MongoException` como reintentable** en el error handler de Kafka. Parecía razonable, pero el clasificador recorre la cadena de causas, y un `DuplicateKeyException` (cuya causa es `MongoWriteException`) se habría reintentado. Lo detectaron los tests y se dejaron solo las excepciones transitorias de Spring Data.

**Errores de la IA que corregí.**
- `application.yml` quedó en `src/main/java/resources`, fuera del classpath; las pruebas pasaban con los valores por defecto. Lo moví a `src/main/resources`.
- En products-api, un timeout simulado que se cancelaba durante el apagado devolvía 200 con cuerpo vacío. Ahora devuelve 503, con su test.
