package product

import (
	"context"
	"errors"
	"testing"
)

func TestMemoryRepository_FindByID(t *testing.T) {
	repo := NewMemoryRepository()
	tests := []struct {
		name       string
		market     Market
		id         string
		wantStatus Status
		wantErr    error
	}{
		{"activo en MX", MarketMX, "PRD-001", StatusActive, nil},
		{"descontinuado solo en MX", MarketMX, "PRD-006", StatusDiscontinued, nil},
		{"mismo producto activo en CO", MarketCO, "PRD-006", StatusActive, nil},
		{"no disponible en el mercado", MarketCO, "PRD-005", "", ErrNotFound},
		{"inexistente", MarketPE, "PRD-999", "", ErrNotFound},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got, err := repo.FindByID(context.Background(), tt.market, tt.id)
			if !errors.Is(err, tt.wantErr) {
				t.Fatalf("err = %v, want %v", err, tt.wantErr)
			}
			if err == nil && got.Status != tt.wantStatus {
				t.Fatalf("status = %s, want %s", got.Status, tt.wantStatus)
			}
		})
	}
}

func TestMemoryRepository_RespectsCancellation(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := NewMemoryRepository().FindByID(ctx, MarketMX, "PRD-001"); !errors.Is(err, context.Canceled) {
		t.Fatalf("err = %v, want context.Canceled", err)
	}
}

func TestSeed_HasAtLeastTenProductsAcrossAllMarkets(t *testing.T) {
	ids := map[string]bool{}
	repo := NewMemoryRepository()
	for _, m := range []Market{MarketMX, MarketCO, MarketPE} {
		if len(repo.byMarket[m]) == 0 {
			t.Fatalf("market %s has no products", m)
		}
		for id := range repo.byMarket[m] {
			ids[id] = true
		}
	}
	if len(ids) < 10 {
		t.Fatalf("distinct products = %d, want >= 10", len(ids))
	}
}

func TestParseMarket(t *testing.T) {
	for _, s := range []string{"MX", "CO", "PE"} {
		if _, ok := ParseMarket(s); !ok {
			t.Errorf("%s should be valid", s)
		}
	}
	for _, s := range []string{"", "mx", "AR"} {
		if _, ok := ParseMarket(s); ok {
			t.Errorf("%q should be invalid", s)
		}
	}
}
