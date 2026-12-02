#!/usr/bin/env bash
# Estado de un pedido en MongoDB (orden + inbox + outbox) o resumen general.
#   scripts/mongo-query.sh ORD-MX-1712345678-001
#   scripts/mongo-query.sh            # conteos por estado
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ORDER_ID="${1:-}"
if [[ -n "$ORDER_ID" ]]; then
  JS="const id='${ORDER_ID//\'/}';
      print('--- orders'); printjson(db.orders.findOne({_id: id}));
      print('--- processed_events (inbox)'); db.processed_events.find({orderId: id}).forEach(printjson);
      print('--- outbox'); db.outbox.find({aggregateId: id}, {payload: 0}).forEach(printjson);"
else
  JS="print('--- orders por estado'); db.orders.aggregate([{\$group:{_id:'\$status', n:{\$sum:1}}}]).forEach(printjson);
      print('--- outbox por estado'); db.outbox.aggregate([{\$group:{_id:'\$status', n:{\$sum:1}}}]).forEach(printjson);
      print('--- processed_events'); print(db.processed_events.countDocuments());"
fi
docker compose -f "$ROOT/docker-compose.yml" exec -T mongo mongosh --quiet orders --eval "$JS"
