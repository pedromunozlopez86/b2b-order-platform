# Liderazgo técnico: plan para un equipo de 4 personas

Supuestos: cuatro ingenieros con experiencia mixta (al menos uno fuerte en Java y Kafka, uno en Go, uno en TypeScript/NestJS), mismo huso horario y el alcance de esta prueba como primer entregable del equipo.

## 1. División del trabajo y ownership

| Persona | Ownership principal | Respaldo de |
|---|---|---|
| **A: Tech Lead** | Propuesta, ADRs, contratos (`contracts/`), dominio y caso de uso de `order-processor` | B |
| **B: Backend Java** | Adaptadores de `order-processor`: Kafka (listener, DLT), MongoDB (transacción, índices), outbox y relay | A |
| **C: Backend Go + plataforma** | `products-api`, `docker-compose`, scripts de demo y la CI | D |
| **D: Backend TypeScript + calidad** | `clients-api`, colección Postman, observabilidad (dashboards y alertas) y tests de contrato | C |

- Ownership no es exclusividad: cada módulo tiene un **respaldo** que revisa sus PR y puede tomarlo si el owner falta (bus factor ≥ 2).
- El dominio queda con el Tech Lead porque concentra las reglas de negocio y las decisiones de redondeo, que son las más caras de corregir después.
- A y B rotan una vez la tarea de "guardia de integración" (ver punto 7) para que ambos conozcan el flujo completo.

## 2. Dependencias

```
contratos (A) ──┬──► products-api (C) ──┐
                ├──► clients-api (D) ───┼──► integración e2e en compose (C + B)
                └──► dominio + caso de uso (A) ──► adaptadores Mongo/Kafka (B) ──┘
compose base (C) ────────────────────────────────► ITs Testcontainers (B)
```

- **Camino crítico:** contratos → caso de uso → adaptadores de persistencia/Kafka → integración. Ahí va la persona más experimentada en Kafka (B) y el Tech Lead.
- **Se rompe el acoplamiento** con stubs: `order-processor` desarrolla contra WireMock con los ejemplos del OpenAPI, sin esperar a que las APIs reales existan. Las APIs se integran al final contra los mismos contratos.

## 3. Contratos previos

Antes de escribir código de servicio (primer PR del repositorio, revisado por los cuatro):

1. JSON Schema de `orders.created.v1` y `orders.processed.v1` con ejemplos válidos e inválidos.
2. OpenAPI de `products-api` y `clients-api` y el **error común** compartido.
3. Headers de la DLT (`dlt-headers.md`) y la tabla de clasificación de errores (Anexo A de la propuesta).
4. Convenciones transversales: `X-Correlation-Id`, nombres de métricas y de transiciones en los logs, formato de fechas y decimales.

Regla: un cambio a `contracts/` entra por PR con aprobación del owner del contrato **y** de al menos un consumidor (CODEOWNERS). Un breaking change crea `.v2`, nunca modifica la v1.

## 4. Git, PR y code review

- **Trunk-based**: `main` siempre desplegable; ramas cortas (`feat/…`, `fix/…`) que viven menos de dos días.
- **Commits convencionales** (`feat(order-processor): …`), con el porqué en el cuerpo cuando no es obvio.
- **PR pequeños** (orientativo: < 400 líneas de código productivo), con descripción de qué, por qué, cómo se probó y riesgos. Plantilla de PR en el repo.
- **Revisión**: 1 aprobación obligatoria del respaldo del módulo; 2 si toca `contracts/`, el modelo de persistencia o la configuración de Kafka. Squash merge.
- Qué se mira en la revisión, en orden: corrección (idempotencia, concurrencia, redondeo) → contrato → tests → legibilidad. Los comentarios de estilo los resuelve el linter, no las personas.
- **Código generado con IA** se revisa con el mismo estándar; el autor responde por él y declara en el PR qué partes generó y qué verificó. `AGENTS.md` es compartido para que todos los agentes sigan las mismas reglas.

## 5. CI

Un pipeline (GitHub Actions) con jobs por servicio filtrados por ruta y un job de integración:

| Job | Se dispara con | Pasos |
|---|---|---|
| `order-processor` | `order-processor/**`, `contracts/**` | `./mvnw verify` (unitarias + ArchUnit + ITs con Testcontainers) |
| `products-api` | `products-api/**`, `contracts/**` | `gofmt`/`go vet`, `go test -race ./...` |
| `clients-api` | `clients-api/**`, `contracts/**` | `npm ci`, lint, `npm test`, `npm run test:e2e` |
| `contracts` | `contracts/**` | `oasdiff breaking` contra `main`, validación de los ejemplos contra los JSON Schema |
| `e2e` | merge a `main` | `docker compose up --build`, los 13 samples + colección Postman, aserciones sobre las topics de salida |

Requisitos de merge: todos los jobs verdes; un fallo intermitente se trata como bug (se arregla o se pone en cuarentena con un issue y responsable, nunca se reintenta hasta que pase). Imágenes etiquetadas con el SHA del commit.

## 6. Criterios técnicos

Son los guardrails de `AGENTS.md`, aplicados en la revisión y, cuando se puede, de forma automática:

- **Dominio puro** (ArchUnit en la CI).
- **`BigDecimal` con `HALF_UP` a 2 decimales** por línea antes de sumar; tests parametrizados con los bordes.
- **Nada de `exists` + `save`**: idempotencia con índices únicos, escrituras condicionales y transacción; cada escenario de idempotencia tiene un test concurrente.
- **Retry en una sola capa**, acotado, con backoff y jitter; los errores definitivos nunca se reintentan.
- **Observabilidad desde el primer PR**: cada transición tiene log estructurado con `orderId`/`eventId` y, si importa operativamente, una métrica.
- **Simplicidad**: una dependencia nueva o un patrón nuevo necesita un argumento escrito en el PR; una decisión difícil de revertir necesita un ADR.

## 7. Entrega incremental y rollback

**Incrementos** (cada uno se puede demostrar y desplegar por sí solo):
1. Contratos + propuesta + ADRs.
2. APIs con simulación de fallos y compose base.
3. Dominio + caso de uso contra stubs.
4. Persistencia idempotente + DLT (sin publicación).
5. Outbox + relay + ITs.
6. Observabilidad, alertas y runbook.

**Despliegue y rollback**:
- Cambios de esquema en Mongo y en contratos en modo **expand → migrate → contract**: primero solo aditivos (índices nuevos, campos opcionales), de modo que la versión anterior del servicio siga funcionando y el rollback sea solo volver a la imagen previa.
- Rollback del worker: redeploy de la imagen anterior (SHA). Es seguro porque el procesamiento es idempotente: los mensajes reentregados no duplican efectos, y el outbox pendiente lo publica cualquier versión.
- Si un bug produjo resultados incorrectos: corregir, desplegar y reprocesar reseteando el offset del consumer group a un instante (`--to-datetime`) o con redrive desde la DLT. Requiere que la corrección emita una `eventVersion` mayor desde el productor o una limpieza controlada de las órdenes afectadas; se decide caso a caso con un runbook escrito.
- Cambios de comportamiento arriesgados detrás de una propiedad de configuración (p. ej. la política de retry), no de un sistema de feature flags.

## 8. Riesgos del plan

| Riesgo | Mitigación |
|---|---|
| El camino crítico (Mongo + Kafka) depende de una sola persona | B y A trabajan en pareja la transacción y la DLT; A es el respaldo explícito |
| Los contratos cambian a mitad de camino | Se cierran en el primer PR; los cambios posteriores siguen la regla de CODEOWNERS y se anuncian en el canal del equipo |
| Integración tardía ("funciona en mi servicio") | Compose y stubs desde el incremento 2; job `e2e` en cada merge a `main` |
| Tests de integración lentos o intermitentes | Contenedores singleton, sin `sleep` fijos (esperas con condición), cuarentena con responsable |
| Exceso de alcance (caché, Schema Registry, Flutter) | El Tech Lead protege el alcance: los opcionales entran solo con el obligatorio en verde y documentado |
| Código de IA aceptado sin entenderlo | Declaración en el PR y revisión con el mismo estándar; los tests de concurrencia y de contrato no se generan sin revisión humana |

## 9. Desacuerdos técnicos

1. **Escribirlo**: quien propone deja en el PR o en un borrador de ADR las opciones, los criterios (corrección, simplicidad, coste operativo, reversibilidad) y su recomendación.
2. **Datos antes que opiniones**: si se puede, un spike acotado (medio día como máximo) o un test que muestre la diferencia; por ejemplo, un IT concurrente para decidir cuántas veces reintentar una transacción.
3. **Decidir según la reversibilidad**: si la decisión es fácil de revertir, decide el owner del módulo; si es cara (modelo de datos, contrato, consistencia), se decide en un ADR con el Tech Lead como desempate.
4. **Disagree and commit**: una vez decidido, todos lo implementan bien. El ADR registra el disenso y una condición concreta para revisarlo ("si el lag supera X, volvemos a evaluar").
5. Los desacuerdos se discuten sobre el diseño, en el PR o en una sesión corta, nunca sobre la persona.

## 10. Definition of Done

Un cambio está terminado cuando:

- [ ] Cumple los contratos de `contracts/`; si los cambia, tiene la aprobación del consumidor y el diff de compatibilidad en verde.
- [ ] Tiene tests del comportamiento nuevo, incluidos los bordes (redondeo, duplicados concurrentes, errores transitorios y definitivos) y, si toca persistencia o mensajería, un IT con Testcontainers.
- [ ] La CI está en verde, incluido el job `e2e` tras el merge.
- [ ] Emite logs estructurados con `orderId`/`eventId` en cada transición nueva y, si aplica, una métrica.
- [ ] Los errores nuevos están clasificados (¿se reintenta?, ¿va a la DLT?, ¿con qué categoría?).
- [ ] La configuración nueva está externalizada y documentada en el README.
- [ ] Las decisiones que contradicen la propuesta están en `implementation-notes.md`; las difíciles de revertir, en un ADR.
- [ ] Fue revisado y aprobado según el punto 4, y se puede revertir desplegando la imagen anterior.
