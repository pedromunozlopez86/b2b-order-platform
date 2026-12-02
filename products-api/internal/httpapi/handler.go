// Package httpapi es el adaptador de transporte HTTP: valida la entrada, delega
// en product.Repository y traduce resultados y errores al contrato JSON.
package httpapi

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"regexp"
	"sync/atomic"

	"github.com/b2b-order-platform/products-api/internal/product"
)

var productIDPattern = regexp.MustCompile(`^[A-Z0-9][A-Z0-9-]{1,39}$`)

// Middleware permite inyectar comportamiento (p. ej. simulación de fallos) sin acoplarlo al handler.
type Middleware func(http.Handler) http.Handler

type Handler struct {
	repo     product.Repository
	logger   *slog.Logger
	draining atomic.Bool
}

func NewHandler(repo product.Repository, logger *slog.Logger) *Handler {
	return &Handler{repo: repo, logger: logger}
}

// StartDraining hace que /health responda 503 para que el balanceador deje de enviar tráfico.
func (h *Handler) StartDraining() { h.draining.Store(true) }

// Routes arma el router con los patrones de Go 1.22 ("GET /products/{productId}").
func (h *Handler) Routes(productMiddleware ...Middleware) http.Handler {
	var products http.Handler = http.HandlerFunc(h.getProduct)
	for i := len(productMiddleware) - 1; i >= 0; i-- {
		products = productMiddleware[i](products)
	}
	mux := http.NewServeMux()
	mux.Handle("GET /products/{productId}", products)
	mux.HandleFunc("GET /health", h.health)
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		WriteError(w, r, http.StatusNotFound, CodeNotFound, "route not found")
	})
	return withRecover(h.logger, withCorrelation(withAccessLog(h.logger, mux)))
}

func (h *Handler) getProduct(w http.ResponseWriter, r *http.Request) {
	productID := r.PathValue("productId")
	if !productIDPattern.MatchString(productID) {
		WriteError(w, r, http.StatusBadRequest, CodeValidation, "productId must match ^[A-Z0-9][A-Z0-9-]{1,39}$")
		return
	}
	rawMarket := r.URL.Query().Get("market")
	if rawMarket == "" {
		WriteError(w, r, http.StatusBadRequest, CodeValidation, "query parameter market is required")
		return
	}
	market, ok := product.ParseMarket(rawMarket)
	if !ok {
		WriteError(w, r, http.StatusBadRequest, CodeValidation, "market must be one of MX, CO, PE")
		return
	}

	p, err := h.repo.FindByID(r.Context(), market, productID)
	switch {
	case err == nil:
		writeJSON(w, http.StatusOK, p)
	case errors.Is(err, product.ErrNotFound):
		WriteError(w, r, http.StatusNotFound, CodeProductNotFound, fmt.Sprintf("product %s not found in market %s", productID, market))
	case errors.Is(err, context.Canceled), errors.Is(err, context.DeadlineExceeded):
		// El cliente se fue: no tiene sentido escribir una respuesta completa.
		h.logger.InfoContext(r.Context(), "request canceled", "productId", productID)
		WriteError(w, r, http.StatusServiceUnavailable, CodeServiceUnavailable, "request canceled")
	default:
		h.logger.ErrorContext(r.Context(), "repository failure", "error", err)
		WriteError(w, r, http.StatusInternalServerError, CodeInternal, "unexpected error")
	}
}

func (h *Handler) health(w http.ResponseWriter, _ *http.Request) {
	if h.draining.Load() {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{"status": "DRAINING"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "UP"})
}
