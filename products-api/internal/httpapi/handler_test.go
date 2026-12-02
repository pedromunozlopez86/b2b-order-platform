package httpapi_test

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/b2b-order-platform/products-api/internal/httpapi"
	"github.com/b2b-order-platform/products-api/internal/product"
)

var quiet = slog.New(slog.NewTextHandler(io.Discard, nil))

type stubRepo struct{ err error }

func (s stubRepo) FindByID(context.Context, product.Market, string) (product.Product, error) {
	return product.Product{}, s.err
}

func do(t *testing.T, h http.Handler, target string, headers map[string]string) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, target, nil)
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func decodeError(t *testing.T, rec *httptest.ResponseRecorder) httpapi.ErrorBody {
	t.Helper()
	var body httpapi.ErrorBody
	if err := json.NewDecoder(rec.Body).Decode(&body); err != nil {
		t.Fatalf("invalid error body: %v", err)
	}
	if body.Code == "" || body.Message == "" || body.Status != rec.Code || body.Path == "" || body.TraceID == "" || body.Timestamp == "" {
		t.Fatalf("error body does not honor the contract: %+v", body)
	}
	return body
}

func TestGetProduct_OK(t *testing.T) {
	h := httpapi.NewHandler(product.NewMemoryRepository(), quiet).Routes()
	rec := do(t, h, "/products/PRD-001?market=MX", map[string]string{"X-Correlation-Id": "evt-1"})

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d", rec.Code)
	}
	if got := rec.Header().Get("X-Correlation-Id"); got != "evt-1" {
		t.Fatalf("correlation id not propagated: %q", got)
	}
	var p product.Product
	if err := json.NewDecoder(rec.Body).Decode(&p); err != nil {
		t.Fatal(err)
	}
	want := product.Product{ProductID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET", Status: product.StatusActive, TaxCategory: product.TaxStandard}
	if p != want {
		t.Fatalf("got %+v, want %+v", p, want)
	}
}

func TestGetProduct_Errors(t *testing.T) {
	h := httpapi.NewHandler(product.NewMemoryRepository(), quiet).Routes()
	tests := []struct {
		name, target string
		status       int
		code         string
	}{
		{"inexistente", "/products/PRD-999?market=MX", 404, httpapi.CodeProductNotFound},
		{"no disponible en el mercado", "/products/PRD-005?market=CO", 404, httpapi.CodeProductNotFound},
		{"market ausente", "/products/PRD-001", 400, httpapi.CodeValidation},
		{"market inválido", "/products/PRD-001?market=AR", 400, httpapi.CodeValidation},
		{"productId inválido", "/products/prd%20001?market=MX", 400, httpapi.CodeValidation},
		{"ruta desconocida", "/nope", 404, httpapi.CodeNotFound},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rec := do(t, h, tt.target, nil)
			if rec.Code != tt.status {
				t.Fatalf("status = %d, want %d", rec.Code, tt.status)
			}
			if body := decodeError(t, rec); body.Code != tt.code {
				t.Fatalf("code = %s, want %s", body.Code, tt.code)
			}
		})
	}
}

func TestGetProduct_RepositoryFailures(t *testing.T) {
	tests := []struct {
		name   string
		err    error
		status int
	}{
		{"error inesperado", errors.New("boom"), 500},
		{"contexto cancelado", context.Canceled, 503},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			h := httpapi.NewHandler(stubRepo{err: tt.err}, quiet).Routes()
			rec := do(t, h, "/products/PRD-001?market=MX", nil)
			if rec.Code != tt.status {
				t.Fatalf("status = %d, want %d", rec.Code, tt.status)
			}
			decodeError(t, rec)
		})
	}
}

func TestGetProduct_PropagatesRequestContext(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	h := httpapi.NewHandler(product.NewMemoryRepository(), quiet).Routes()
	req := httptest.NewRequest(http.MethodGet, "/products/PRD-001?market=MX", nil).WithContext(ctx)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("canceled request should not hit the catalog, status = %d", rec.Code)
	}
}

func TestHealth_UpAndDraining(t *testing.T) {
	handler := httpapi.NewHandler(product.NewMemoryRepository(), quiet)
	h := handler.Routes()
	if rec := do(t, h, "/health", nil); rec.Code != http.StatusOK {
		t.Fatalf("health status = %d", rec.Code)
	}
	handler.StartDraining()
	if rec := do(t, h, "/health", nil); rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("draining health status = %d", rec.Code)
	}
}
