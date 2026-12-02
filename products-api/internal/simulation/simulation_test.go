package simulation_test

import (
	"context"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/b2b-order-platform/products-api/internal/httpapi"
	"github.com/b2b-order-platform/products-api/internal/product"
	"github.com/b2b-order-platform/products-api/internal/simulation"
)

func newServer(timeout time.Duration) http.Handler {
	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	return httpapi.NewHandler(product.NewMemoryRepository(), logger).
		Routes(simulation.New(timeout, "productId").Middleware)
}

func get(h http.Handler, target, simulate string) *httptest.ResponseRecorder {
	req := httptest.NewRequest(http.MethodGet, target, nil)
	if simulate != "" {
		req.Header.Set(simulation.Header, simulate)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func TestHeaderSimulation(t *testing.T) {
	h := newServer(time.Second)
	for _, tc := range []struct {
		header string
		status int
	}{{"404", 404}, {"429", 429}, {"500", 500}, {"502", 502}, {"503", 503}, {"teapot", 400}} {
		rec := get(h, "/products/PRD-001?market=MX", tc.header)
		if rec.Code != tc.status {
			t.Errorf("header %s: status = %d, want %d", tc.header, rec.Code, tc.status)
		}
	}
}

func TestRateLimitIncludesRetryAfter(t *testing.T) {
	rec := get(newServer(time.Second), "/products/PRD-001?market=MX", "429")
	if rec.Header().Get("Retry-After") == "" {
		t.Fatal("429 must include Retry-After")
	}
}

func TestReservedIDs(t *testing.T) {
	h := newServer(time.Second)
	if rec := get(h, "/products/PRD-ERR-503?market=MX", ""); rec.Code != 503 {
		t.Fatalf("PRD-ERR-503 status = %d", rec.Code)
	}
	if rec := get(h, "/products/PRD-ERR-429?market=PE", ""); rec.Code != 429 {
		t.Fatalf("PRD-ERR-429 status = %d", rec.Code)
	}
}

func TestFlakyFailsTwiceThenSucceeds(t *testing.T) {
	h := newServer(time.Second)
	want := []int{503, 503, 200, 503, 503, 200}
	for i, w := range want {
		if rec := get(h, "/products/PRD-FLAKY-503?market=MX", ""); rec.Code != w {
			t.Fatalf("call %d: status = %d, want %d", i+1, rec.Code, w)
		}
	}
}

func TestTimeoutElapses(t *testing.T) {
	rec := get(newServer(20*time.Millisecond), "/products/PRD-ERR-TIMEOUT?market=MX", "")
	if rec.Code != http.StatusGatewayTimeout {
		t.Fatalf("status = %d", rec.Code)
	}
}

func TestTimeoutHonorsClientCancellation(t *testing.T) {
	h := newServer(time.Hour)
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Millisecond)
	defer cancel()
	req := httptest.NewRequest(http.MethodGet, "/products/PRD-001?market=MX", nil).WithContext(ctx)
	req.Header.Set(simulation.Header, "timeout")

	rec := httptest.NewRecorder()
	done := make(chan struct{})
	go func() { h.ServeHTTP(rec, req); close(done) }()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("handler did not release the request after client cancellation")
	}
	if rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("canceled request must never answer an empty 200, got %d", rec.Code)
	}
}
