# Notas de implementación

Contraste entre lo construido y [`architecture-proposal.md`](architecture-proposal.md), que se escribió antes del código y no se reescribió después: las desviaciones se registran aquí.

## 1. Diferencias con la propuesta inicial

| # | Propuesta | Implementado | Motivo |
|---|---|---|---|
| D1 | Transacción de Mongo reintentada **3 veces** ante `TransientTransactionError` / `WriteConflict` (§6) | **5 intentos**, backoff `min(200 ms, 10 ms·2ⁿ)` + jitter | Con varios consumidores escribiendo el mismo `orderId` (redrive, rebalanceo; el IT de 8 versiones concurrentes lo ejercita), el `WriteConflict` puede repetirse más de 3 veces seguidas. Agotar los intentos manda el mensaje al error handler, que es mucho más caro; con backoff corto, 5 intentos cuestan menos de 1 s |
| D2 | clients-api probado con **Jest** (§10) | **Vitest** + Supertest | El scaffolding de NestJS 12 ya trae Vitest; cambiarlo no aportaba nada |
| D3 | Spring Boot 3.x vía Spring Initializr | `pom.xml` manual con **Boot 3.5.16** | Initializr ya solo ofrece 4.x; el enunciado exige 3.x |
| D4 | Índices creados por `infra/mongo/init.js` | `order-processor` crea colecciones e índices al arrancar (`MongoIndexes`), con los mismos nombres que `init.js` | El servicio es el owner del esquema: funciona igual en compose, en Testcontainers y en un entorno nuevo sin pasos manuales. `init.js` queda como referencia y para auditoría |
| D5 | Anexo A: "cliente y productos (en paralelo) ≈ 13 s" | Cliente **y luego** productos, en secuencia; el fan-out en paralelo es solo entre productos | Un cliente bloqueado o inexistente rechaza el pedido sin llamar a products-api (sample 02). El peor caso de ~13 s ya era la suma secuencial; "en paralelo" era una errata |
| D6 | `Retry-After` "con tope" | Si supera `max-retry-after` (2 s) se cortan los reintentos de inmediato → `TECHNICAL_FAILURE` + DLT | Esperar un `Retry-After` largo bloquearía la partición; lo honesto es delegar en el redrive |
| D7 | Retry de persistencia en el error handler | `DefaultErrorHandler` con 2 reintentos (3 intentos, 1 s ×2) **solo** para `TransientDataAccessException` y `DataAccessResourceFailureException` | Ver hallazgo H3: marcar `MongoException` como reintentable reintentaba `DuplicateKeyException` |

Lo demás coincide con la propuesta: dominio puro (verificado con ArchUnit), virtual threads + `concurrency = 3`, inbox + `findAndReplace` condicionado por versión + outbox en una transacción, publicación inline con lease y relay de respaldo, DLT con bytes originales y headers `x-*`, logs ECS con MDC propagado al fan-out y las métricas del Anexo B con los mismos nombres y tags.

## 2. Hallazgos durante la implementación

- **H1. `application.yml` fuera del classpath.** Quedó en `src/main/java/resources`; los tests unitarios pasaban porque no dependen de él. Se detectó al montar la integración y se movió a `src/main/resources`. Lección: un smoke test que verifique una propiedad no trivial del contexto lo habría detectado antes.
- **H2. 200 vacío en products-api.** Un timeout simulado cancelado por el apagado (SIGTERM) respondía 200 sin cuerpo. Ahora devuelve 503 con el error común; tiene su test. Se encontró probando el graceful shutdown a mano.
- **H3. Clasificador de excepciones de Spring Kafka.** Con `defaultFalse()`, `BinaryExceptionClassifier` recorre la cadena de causas. `DuplicateKeyException` tiene como causa `MongoWriteException` (subclase de `MongoException`), así que marcar `MongoException` como reintentable reintentaba un error definitivo. Se dejaron solo las excepciones transitorias de Spring Data, con un test.
- **H4. Normalización de decimales en los tests.** `ObjectMapper.readTree` convierte `2100.10` en `2100.1`; las aserciones sobre decimales se hacen sobre el JSON crudo. El mapper de salida usa `WRITE_BIGDECIMAL_AS_PLAIN`.
- **H5. Mapper de entrada estricto.** Se desactivaron `ACCEPT_FLOAT_AS_INT` y `ALLOW_COERCION_OF_SCALARS` (`"quantity": "3"` o `2.5` son errores de validación, no conversiones silenciosas) y se activó `FAIL_ON_TRAILING_TOKENS`. Los campos desconocidos se ignoran (*tolerant reader*). El mensaje de error en la DLT incluye la ruta JSON (`$.items[0].quantity`) pero no el valor.
- **H6. Headers binarios en la DLT.** Spring Kafka agrega `kafka_dlt-original-partition`/`offset` en binario; `grep` en macOS los trataba como archivo binario. `scripts/consume.sh` usa `LC_ALL=C grep -a`.
- **H7. Testcontainers con OrbStack.** OrbStack no crea `/var/run/docker.sock`; hay que exportar `DOCKER_HOST` y `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE` (documentado en el README).
- **H8. Tópicos sin autocreación.** El broker tiene `auto.create.topics.enable=false` y `kafka-init` crea los tópicos con 3 particiones; así un typo en la configuración falla rápido en lugar de crear un tópico de una partición.
- **H9. Limpieza del scaffolding.** Se quitaron `.agents/`, `.claude/` y `@nestjs/observe` que trae el generador de NestJS 12: no los usa el servicio.

## 3. Deuda técnica consciente

| Deuda | Por qué se acepta hoy | Cuándo pagarla |
|---|---|---|
| Redrive manual (copiar value + key de la DLT al tópico de origen) | Es seguro gracias a la idempotencia; el volumen esperado es bajo | Cuando la DLT reciba más de unos pocos mensajes por semana: herramienta de redrive con filtro por categoría |
| `TECHNICAL_FAILURE` no emite evento en `orders.processed.v1` | El contrato de salida solo define `APPROVED`/`REJECTED`; un fallo técnico no es una decisión de negocio | Si los consumidores necesitan saber que un pedido está "en espera" |
| Sin CI | Fuera del alcance acordado de la prueba | Primer paso del plan en `technical-leadership.md` |
| Compatibilidad de contratos validada solo por tests (JSON Schema) | No hay pipeline donde correr `oasdiff` | Junto con la CI |
| Pinning de virtual threads (`synchronized` en clientes de Java 21) | Volumen bajo, `concurrency` acotada | Migración a Java 25 LTS (JEP 491) |
| Datos semilla en memoria en las APIs | Es el alcance pedido | No aplica fuera de la prueba |
| Orden de publicación garantizado solo con una instancia del relay | Con varias, el consumidor puede usar la `eventVersion` copiada | Si se escala a varias instancias y un consumidor necesita orden estricto |

## 4. Pendientes

1. CI con un job por servicio (filtros por ruta), ITs con Testcontainers y diff de contratos.
2. Reglas de alerta sobre las métricas existentes: `outbox_oldest_pending_seconds > 60`, tasa de `orders_dead_lettered_total` por categoría y lag del consumer group.
3. Herramienta de redrive desde la DLT.
4. Prueba de carga para fijar `concurrency`, particiones y `max-parallelism` con datos y no por estimación.

## 5. Riesgos residuales

- **Caída prolongada de una dependencia vacía el tópico hacia la DLT.** Si clients-api o products-api están caídos varios minutos, cada pedido agota sus 3 intentos y termina en `TECHNICAL_FAILURE` + DLT. No se pierde nada (el redrive es seguro), pero la DLT se llena y el redrive pasa a ser masivo. Lo mismo ocurre con Mongo caído (`PERSISTENCE_ERROR` tras 3 intentos).
- **Duplicado en la salida.** Si el proceso muere entre el `send` y la marca `PUBLISHED`, el relay reenvía el mismo evento con el mismo `eventId`. Los consumidores deben deduplicar (documentado en el contrato).
- **Head-of-line blocking.** Un pedido con dependencias lentas retiene su partición hasta ~13 s. Acotado, pero un pico de lentitud en una API se traduce en lag.
- **TTL del inbox (30 días).** Un duplicado que llegue después lo frena el filtro de versión de `orders`; solo quedaría expuesto si la orden también se hubiera borrado.
- **Contención en el mismo `orderId`.** Con muchas escrituras concurrentes sobre un pedido, 5 intentos de transacción podrían agotarse; el mensaje volvería por el error handler y, en el peor caso, a la DLT.

## 6. Siguiente cambio

**Pausar el consumo cuando una dependencia está caída, en lugar de llenar la DLT.** Un circuit breaker por dependencia (Resilience4j, la evolución ya prevista en la propuesta §11) que, al abrirse, pause el contenedor del listener (`MessageListenerContainer.pause()`) y lo reanude con el half-open. El backlog se queda en Kafka (que ya es la cola durable y conserva el orden), la DLT vuelve a contener solo lo que necesita intervención humana, y no hace falta redrive masivo tras un incidente. Es el riesgo residual de mayor impacto operativo y el cambio no toca el dominio ni el caso de uso: solo los adaptadores HTTP y la configuración de mensajería.
