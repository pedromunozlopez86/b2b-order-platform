# Contrato `orders.processing.dlt`

- **Owner:** equipo order-processor.
- **Value:** bytes **originales** del mensaje de `orders.created.v1`, sin modificar (incluso si no era JSON válido).
- **Key:** key original (`orderId`) → misma afinidad de partición en un redrive.
- **Redrive:** copiar value y key al tópico `orders.created.v1`. Es seguro porque el procesamiento es idempotente.

## Headers de metadata (UTF-8)

| Header | Obligatorio | Descripción |
|---|---|---|
| `x-error-category` | Sí | `VALIDATION_ERROR`, `EXTERNAL_TRANSIENT`, `EXTERNAL_PERMANENT`, `VERSION_CONFLICT`, `PERSISTENCE_ERROR`, `UNEXPECTED_ERROR` |
| `x-error-cause` | Sí | Causa resumida (≤ 500 caracteres), **sin payload ni datos sensibles** |
| `x-attempts` | Sí | Cantidad de intentos realizados antes de enviar a la DLT |
| `x-order-id` | Si se obtuvo | `orderId` del evento |
| `x-event-id` | Si se obtuvo | `eventId` del evento |
| `x-event-version` | Si se obtuvo | `eventVersion` del evento |
| `x-failed-at` | Sí | Timestamp ISO-8601 UTC del envío a la DLT |
| `x-component` | Sí | Componente que reportó el fallo, p. ej. `order-processor` o `order-processor/clients-api` |
| `kafka_dlt-original-topic` / `-partition` / `-offset` / `-timestamp` / `-consumer-group` | Sí (Spring Kafka) | Origen exacto del mensaje |
| `kafka_dlt-exception-fqcn` / `-message` | Sí (Spring Kafka) | Clase y mensaje de la excepción (no se incluye el stacktrace) |

## Semántica por categoría

| Categoría | ¿Redrive útil? | Acción sugerida |
|---|---|---|
| `VALIDATION_ERROR` | No | Corregir el productor y reemitir con un nuevo `eventId` |
| `EXTERNAL_TRANSIENT` | Sí | Redrive cuando la dependencia se recupere (el pedido queda en `TECHNICAL_FAILURE` hasta entonces) |
| `EXTERNAL_PERMANENT` | Tras corregir | Revisar el contrato o los datos de la dependencia |
| `VERSION_CONFLICT` | No | Bug del productor: dos eventos distintos con la misma versión |
| `PERSISTENCE_ERROR` | Sí | Redrive tras recuperar MongoDB |
| `UNEXPECTED_ERROR` | Tras el fix | Bug de order-processor |
