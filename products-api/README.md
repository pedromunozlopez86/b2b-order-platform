# products-api (Go)

Catálogo de productos por mercado. Contrato: [`contracts/openapi/products-api.yaml`](../contracts/openapi/products-api.yaml).

```bash
go test -race ./...                         # unitarias + handler
go run ./cmd/server                         # :8081
curl -s 'localhost:8081/products/PRD-001?market=MX'
curl -s -H 'X-Simulate-Error: 429' 'localhost:8081/products/PRD-001?market=MX'   # requiere FAILURE_SIMULATION_ENABLED=true
```

| Variable | Default | Descripción |
|---|---|---|
| `PORT` | `8081` | Puerto HTTP |
| `FAILURE_SIMULATION_ENABLED` | `false` | Activa `X-Simulate-Error` y los IDs reservados `PRD-ERR-*` / `PRD-FLAKY-503` |
| `SIMULATED_TIMEOUT` | `5s` | Duración del timeout simulado |
| `SHUTDOWN_TIMEOUT` | `10s` | Tiempo máximo de drenado en el apagado controlado |
| `LOG_LEVEL` | `INFO` | Nivel de `slog` (JSON) |

## Decisiones
- **Librería estándar (`net/http`)**: Go 1.22 trae routing por método y comodines (`GET /products/{productId}`). Para un endpoint, un framework (Gin/Echo/Chi) solo agrega dependencias y superficie de CVEs. Si el servicio creciera (muchas rutas, middlewares de terceros), Chi es la opción natural porque es compatible con `net/http`.
- **Capas**: `internal/product` (modelo + puerto `Repository`) no conoce HTTP; `internal/httpapi` valida, traduce errores y no conoce el almacenamiento. Para reemplazar la implementación en memoria basta otra implementación de `Repository` (p. ej. Postgres), sin tocar el handler ni los consumidores.
- **Contexto**: cada petición hereda el contexto raíz (cancelado con SIGTERM) y el del cliente; el repositorio y el timeout simulado respetan la cancelación.
- **Apagado controlado**: con SIGTERM, `/health` pasa a 503 (drenado), `Shutdown` espera las peticiones en curso hasta `SHUTDOWN_TIMEOUT`.
- **Simulación**: middleware separado y desactivado por defecto; nunca se activa en producción.
