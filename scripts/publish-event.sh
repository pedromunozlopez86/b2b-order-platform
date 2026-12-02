#!/usr/bin/env bash
# Publica los eventos de un archivo de samples en orders.created.v1.
# Formato: una línea por mensaje "key|value"; las líneas con # se ignoran.
# {{RUN}} se reemplaza por un sufijo único para que la demo se pueda repetir.
#   scripts/publish-event.sh scripts/samples/01-approved.events
#   RUN=demo1 scripts/publish-event.sh scripts/samples/04-duplicate.events
set -euo pipefail
[[ $# -ge 1 ]] || { echo "uso: $0 <archivo.events> [topic]" >&2; exit 2; }
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FILE="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
TOPIC="${2:-orders.created.v1}"
RUN="${RUN:-$(date +%s)}"

sed "s/{{RUN}}/${RUN}/g" "$FILE" | grep -Ev '^[[:space:]]*(#|$)' |
  docker compose -f "$ROOT/docker-compose.yml" exec -T kafka /opt/kafka/bin/kafka-console-producer.sh \
    --bootstrap-server kafka:29092 --topic "$TOPIC" \
    --property parse.key=true --property key.separator='|'
echo "publicado $(basename "$FILE") en $TOPIC con RUN=${RUN}"
