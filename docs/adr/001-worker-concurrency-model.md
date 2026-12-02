# ADR 001 — Modelo de concurrencia y procesamiento del worker

- **Estado:** Aceptado
- **Fecha:** 2026-12-02
- **Contexto de decisión:** `order-processor` (Java 21, Spring Boot 3.5)

## Contexto

El worker consume `orders.created.v1`. Por cada evento hace **1 llamada a `clients-api` + N llamadas a `products-api`** (I/O bloqueante, de hasta 2 s cada una, con reintentos), persiste en MongoDB y publica en Kafka. Necesitamos:

1. Rendimiento suficiente sin bloquear hilos del SO esperando I/O.
2. **Orden por pedido** (los eventos de un mismo `orderId` no deben procesarse en paralelo de forma descoordinada).
3. Una política de **commit de offsets** que nunca confirme un registro sin un resultado durable.
4. Código depurable y trazable (MDC, stack traces legibles) por un equipo de 4 personas con experiencia mixta.

## Opciones consideradas

| Opción | Pros | Contras |
|---|---|---|
| **A. Imperativo + virtual threads (Java 21)** | Código secuencial, legible y testeable; I/O barato; MDC/ThreadLocal funcionan; Spring Boot 3.2+ lo soporta de forma nativa (`spring.threads.virtual.enabled`) | *Pinning* con `synchronized` en Java 21 (resuelto en Java 24, JEP 491); hay que propagar el MDC a mano a los hilos hijos |
| B. Reactivo (WebFlux + Reactor Kafka) | Backpressure de punta a punta; máxima eficiencia | Curva de aprendizaje, stack traces opacos, MDC complejo, Reactor Kafka en mantenimiento; complejidad desproporcionada para el volumen |
| C. Imperativo + pool de hilos de plataforma | Conocido | El pool limita la concurrencia de I/O; hay que dimensionar pools por dependencia |

## Decisión

**Opción A: modelo imperativo sobre virtual threads.**

- `spring.threads.virtual.enabled=true`: los hilos del listener de Kafka y de las tareas `@Scheduled` son virtuales.
- **Paralelismo entre pedidos = particiones.** `concurrency = 3` = número de particiones de `orders.created.v1`. Cada partición se procesa **secuencialmente**, en orden, y la clave `orderId` garantiza que los eventos de un pedido caigan en la misma partición.
- **Paralelismo dentro de un pedido:** las consultas de productos se lanzan en paralelo sobre `Executors.newVirtualThreadPerTaskExecutor()` (un executor por fan-out, cerrado con *try-with-resources*). El MDC se copia explícitamente a cada tarea. Se descartó `StructuredTaskScope` por ser *preview* en Java 21.
- **Fail-fast barato:** se consulta primero el cliente; si el pedido ya se sabe rechazado (cliente inexistente, bloqueado o de otro mercado), no se consultan productos.
- **Llamadas HTTP:** `RestClient` sobre `java.net.http.HttpClient`: timeout de conexión 1 s y de lectura 2 s; reintentos solo en el adaptador (3 intentos, backoff exponencial con jitter, `Retry-After` con tope).

### Política de offsets

- `enable.auto.commit=false`, `AckMode.RECORD`: el contenedor confirma **cada registro** tras procesarlo con éxito o tras enviarlo a la DLT.
- Un registro se considera "terminado" solo cuando su efecto es **durable**: transacción de Mongo comprometida (incluido el outbox) o publicación confirmada en la DLT.
- Errores de infraestructura (Mongo no disponible) → `DefaultErrorHandler` hace *seek* y reintenta con backoff (1 s, 2 s; 3 intentos) y después manda a la DLT `PERSISTENCE_ERROR`. Si la propia DLT falla, el registro **no** se confirma y se reentrega; es seguro por la idempotencia.
- `max.poll.records=50` y `max.poll.interval.ms=300000`: el peor caso por registro (~15 s con reintentos) nunca expulsa al consumidor del grupo.

## Consecuencias

- ✅ Código de negocio 100 % secuencial y testeable sin Kafka (los puertos son interfaces).
- ✅ El throughput escala **añadiendo particiones e instancias**, no con más hilos: es predecible y respeta el orden por pedido.
- ✅ El *head-of-line blocking* está acotado por los timeouts y el máximo de reintentos: un pedido lento retrasa como máximo ~15 s su partición.
- ⚠️ Un pedido con muchos productos abre muchas conexiones en paralelo. Si el catálogo lo requiere, el siguiente paso es un `Semaphore` por dependencia (*bulkhead*) o un endpoint batch `GET /products?ids=` (anotado como evolución).
- ⚠️ El *pinning* de virtual threads en Java 21 es aceptable para este volumen; se elimina al migrar a Java 25 LTS.
- 🔁 **Reversibilidad:** desactivar los virtual threads es una propiedad; el código no cambia.
