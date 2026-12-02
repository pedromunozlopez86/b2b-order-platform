#!/usr/bin/env bash
# Lee un tópico desde el inicio (con key y headers) y filtra opcionalmente por texto.
#   scripts/consume.sh orders.processed.v1
#   scripts/consume.sh orders.processing.dlt 1712345678     # filtra por RUN
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TOPIC="${1:-orders.processed.v1}"
FILTER="${2:-}"
docker compose -f "$ROOT/docker-compose.yml" exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server kafka:29092 --topic "$TOPIC" --from-beginning --timeout-ms "${TIMEOUT_MS:-5000}" \
  --property print.key=true --property print.headers=true --property key.separator=' | ' 2>/dev/null |
  { if [[ -n "$FILTER" ]]; then LC_ALL=C grep -a -- "$FILTER" || true; else cat; fi; }
