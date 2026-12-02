// Package simulation inyecta fallos deterministas para pruebas y demos.
// Está desactivado por defecto (FAILURE_SIMULATION_ENABLED=false) y vive fuera del handler.
//
// Disparadores:
//   - Header X-Simulate-Error: 400 | 404 | 429 | 500 | 502 | 503 | timeout
//   - IDs reservados: <PREFIX>-ERR-<400|404|429|500|502|503|TIMEOUT>
//   - <PREFIX>-FLAKY-503: falla las llamadas 1 y 2 de cada ciclo de 3 (la 3.ª responde normalmente).
package simulation

import (
	"net/http"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/b2b-order-platform/products-api/internal/httpapi"
)

const Header = "X-Simulate-Error"

type Simulator struct {
	timeout  time.Duration
	pathKey  string
	mu       sync.Mutex
	counters map[string]*atomic.Int64
}

// New crea el simulador. pathKey es el nombre del parámetro de ruta con el id (p. ej. "productId").
func New(timeout time.Duration, pathKey string) *Simulator {
	return &Simulator{timeout: timeout, pathKey: pathKey, counters: map[string]*atomic.Int64{}}
}

// Decide devuelve el fallo a simular ("" si no aplica): un status HTTP en texto o "timeout".
func (s *Simulator) Decide(r *http.Request) string {
	if v := strings.ToLower(strings.TrimSpace(r.Header.Get(Header))); v != "" {
		return v
	}
	id := r.PathValue(s.pathKey)
	if i := strings.Index(id, "-ERR-"); i >= 0 {
		return strings.ToLower(id[i+len("-ERR-"):])
	}
	if strings.HasSuffix(id, "-FLAKY-503") {
		if s.counter(id).Add(1)%3 != 0 {
			return "503"
		}
	}
	return ""
}

func (s *Simulator) counter(id string) *atomic.Int64 {
	s.mu.Lock()
	defer s.mu.Unlock()
	c, ok := s.counters[id]
	if !ok {
		c = &atomic.Int64{}
		s.counters[id] = c
	}
	return c
}

// Middleware aplica el fallo decidido antes de llegar al handler real.
func (s *Simulator) Middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch decision := s.Decide(r); decision {
		case "":
			next.ServeHTTP(w, r)
		case "timeout":
			select {
			case <-time.After(s.timeout):
				httpapi.WriteError(w, r, http.StatusGatewayTimeout, httpapi.CodeGatewayTimeout, "simulated timeout")
			case <-r.Context().Done():
				// Cliente que abandonó o servidor apagándose: se libera la goroutine.
				// Se responde 503 para que nunca salga un 200 vacío (si el cliente ya no está, la escritura es inocua).
				httpapi.WriteError(w, r, http.StatusServiceUnavailable, httpapi.CodeServiceUnavailable, "request canceled")
			}
		default:
			status, err := strconv.Atoi(decision)
			if err != nil || status < 400 || status > 599 {
				httpapi.WriteError(w, r, http.StatusBadRequest, httpapi.CodeValidation, "unsupported "+Header+" value")
				return
			}
			httpapi.WriteError(w, r, status, httpapi.CodeForStatus(status), "simulated failure "+decision)
		}
	})
}
