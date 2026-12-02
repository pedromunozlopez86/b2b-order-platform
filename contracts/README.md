# Contratos

Fuente de verdad de las interfaces entre componentes. Cualquier cambio entra por PR, con aprobación del owner y de al menos un consumidor (ver `docs/architecture-proposal.md` §8).

| Contrato | Archivo | Owner |
|---|---|---|
| `orders.created.v1` | `events/orders.created.v1.schema.json` | Captura de pedidos |
| `orders.processed.v1` | `events/orders.processed.v1.schema.json` | order-processor |
| `orders.processing.dlt` | `events/dlt-headers.md` | order-processor |
| Products API | `openapi/products-api.yaml` | Catálogo |
| Clients API | `openapi/clients-api.yaml` | Clientes |
| Error común | `openapi/common-error.yaml` | Plataforma (compartido) |

Los JSON Schema se validan en los tests de `order-processor` (ejemplos y eventos emitidos reales).
