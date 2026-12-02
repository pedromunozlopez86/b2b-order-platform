// Referencia del modelo de datos de order-processor (db "orders").
// order-processor crea estos índices al arrancar (es el owner del esquema); este script
// es idempotente y sirve para auditar o preparar un entorno a mano:
//   docker compose exec mongo mongosh orders /infra/init.js
const db0 = db.getSiblingDB('orders');

// orders: _id = orderId. Una sola versión vigente por pedido.
db0.orders.createIndex({ status: 1, processedAt: -1 }, { name: 'status_processedAt' });

// processed_events (inbox): _id = eventId -> unicidad = idempotencia por evento.
// TTL 30 días > retención de orders.created.v1 (7 días).
db0.processed_events.createIndex({ processedAt: 1 }, { name: 'ttl_processedAt', expireAfterSeconds: 2592000 });
db0.processed_events.createIndex({ orderId: 1 }, { name: 'orderId' });

// outbox: _id = eventId de salida (estable entre reintentos de publicación).
db0.outbox.createIndex({ status: 1, nextAttemptAt: 1 }, { name: 'status_nextAttemptAt' });
db0.outbox.createIndex({ aggregateId: 1 }, { name: 'aggregateId' });
// Solo los documentos PUBLISHED tienen publishedAt: los PENDING nunca expiran.
db0.outbox.createIndex({ publishedAt: 1 }, { name: 'ttl_publishedAt', expireAfterSeconds: 604800 });

printjson({ orders: db0.orders.getIndexes().length, processed_events: db0.processed_events.getIndexes().length, outbox: db0.outbox.getIndexes().length });
