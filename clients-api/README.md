# clients-api (NestJS)

Maestro de clientes B2B. Contrato: [`contracts/openapi/clients-api.yaml`](../contracts/openapi/clients-api.yaml).

```bash
npm ci
npm test            # unitarias (Vitest)
npm run test:e2e    # e2e con supertest sobre el AppModule real
npm run lint && npm run build
npm run start:prod  # :8082
curl -s localhost:8082/clients/CLI-99821
FAILURE_SIMULATION_ENABLED=true npm run start:prod
curl -si -H 'X-Simulate-Error: 429' localhost:8082/clients/CLI-99821
```

| Variable | Default | Descripción |
|---|---|---|
| `PORT` | `8082` | Puerto HTTP |
| `FAILURE_SIMULATION_ENABLED` | `false` | Activa `X-Simulate-Error` y los IDs reservados `CLI-ERR-*` / `CLI-FLAKY-503` |
| `SIMULATED_TIMEOUT_MS` | `5000` | Duración del timeout simulado (responde 504; si el cliente corta, se liberan recursos) |

Una configuración inválida hace fallar el arranque (*fail fast*) en vez de aplicar valores por defecto en silencio.

## Clientes semilla
| clientId | Mercado | Estado | Segmento | Régimen | Uso en la demo |
|---|---|---|---|---|---|
| CLI-99821 | MX | ACTIVE | WHOLESALE | GENERAL | Ejemplo del enunciado (aprobado) |
| CLI-10002 | MX | ACTIVE | RETAIL | SIMPLIFIED | Sin descuento por volumen |
| CLI-10003 | MX | BLOCKED | WHOLESALE | GENERAL | Rechazo `CLIENT_BLOCKED` |
| CLI-20001 | CO | ACTIVE | WHOLESALE | GENERAL | Mercado CO |
| CLI-20002 | CO | ACTIVE | RETAIL | EXEMPT | Impuesto 0 |
| CLI-30001 | PE | ACTIVE | WHOLESALE | GENERAL | Mercado PE |
| CLI-30002 | PE | BLOCKED | RETAIL | SIMPLIFIED | Rechazo `CLIENT_BLOCKED` |
| CLI-30003 | PE | ACTIVE | WHOLESALE | EXEMPT | Impuesto 0 |
| CLI-FLAKY-503 | MX | ACTIVE | WHOLESALE | GENERAL | Con simulación: 503, 503, 200 (prueba de reintentos) |

## Decisiones
- **Capas**: `controller` (solo transporte) → `service` (caso de uso) → `ClientsRepository` (clase abstracta usada como token de DI). El dominio lanza `ClientNotFoundError`, que no depende de HTTP; el filtro global lo traduce a `404 CLIENT_NOT_FOUND`. Para reemplazar el almacenamiento en memoria basta otro provider de `ClientsRepository`.
- **Errores**: un único `ApiExceptionFilter` produce el contrato común `{code,message,status,path,traceId,timestamp}` (idéntico al de products-api), incluso para rutas desconocidas y errores no controlados, sin filtrar detalles internos.
- **Validación**: `ValidationPipe` global con DTO de parámetro (`@Matches` del patrón de ID del contrato) → `400 VALIDATION_ERROR`.
- **Simulación de fallos**: interceptor global (`APP_INTERCEPTOR`), fuera del controller y desactivado por defecto.
- **Correlación y logs**: middleware que propaga `X-Correlation-Id` (order-processor envía el `eventId`), lo devuelve como `traceId` y emite un access log JSON (`ConsoleLogger({ json: true })`).
- **Apagado controlado**: `enableShutdownHooks()`; con SIGTERM, `/health` responde 503 `DRAINING` mientras Nest cierra el servidor HTTP, que termina las peticiones en curso.
- **Herramientas del scaffold de Nest 12**: Vitest (en lugar de Jest), oxlint y ESM. Se eliminaron `@nestjs/observe` y `@nestjs/mau` (telemetría y despliegue en la nube que no aportan a la prueba).
