package product

import "context"

type catalogEntry struct {
	product      Product
	availability map[Market]Status
}

// MemoryRepository es un catálogo inmutable en memoria, seguro para uso concurrente.
type MemoryRepository struct {
	byMarket map[Market]map[string]Product
}

func NewMemoryRepository() *MemoryRepository {
	return newMemoryRepository(seed())
}

func newMemoryRepository(entries []catalogEntry) *MemoryRepository {
	r := &MemoryRepository{byMarket: map[Market]map[string]Product{}}
	for _, e := range entries {
		for market, status := range e.availability {
			if r.byMarket[market] == nil {
				r.byMarket[market] = map[string]Product{}
			}
			p := e.product
			p.Status = status
			r.byMarket[market][p.ProductID] = p
		}
	}
	return r
}

func (r *MemoryRepository) FindByID(ctx context.Context, market Market, productID string) (Product, error) {
	// Una implementación real haría I/O: respetamos la cancelación igual que ella.
	if err := ctx.Err(); err != nil {
		return Product{}, err
	}
	p, ok := r.byMarket[market][productID]
	if !ok {
		return Product{}, ErrNotFound
	}
	return p, nil
}

const (
	a = StatusActive
	d = StatusDiscontinued
)

func seed() []catalogEntry {
	all := func(s Status) map[Market]Status { return map[Market]Status{MarketMX: s, MarketCO: s, MarketPE: s} }
	return []catalogEntry{
		{Product{ProductID: "PRD-001", Name: "Bebida 600 ml", SKU: "BEB-600-PET", TaxCategory: TaxStandard}, all(a)},
		{Product{ProductID: "PRD-002", Name: "Agua mineral 1 L", SKU: "AGU-1L-PET", TaxCategory: TaxStandard}, all(a)},
		{Product{ProductID: "PRD-003", Name: "Arroz grano largo 1 kg", SKU: "ARR-1KG", TaxCategory: TaxReduced}, all(a)},
		{Product{ProductID: "PRD-004", Name: "Leche entera 1 L", SKU: "LEC-1L-UHT", TaxCategory: TaxExempt}, all(a)},
		{Product{ProductID: "PRD-005", Name: "Aceite vegetal 900 ml", SKU: "ACE-900", TaxCategory: TaxReduced}, map[Market]Status{MarketMX: a, MarketPE: a}},
		{Product{ProductID: "PRD-006", Name: "Detergente 3 kg", SKU: "DET-3KG", TaxCategory: TaxStandard}, map[Market]Status{MarketMX: d, MarketCO: a, MarketPE: a}},
		{Product{ProductID: "PRD-007", Name: "Galletas surtidas 500 g", SKU: "GAL-500", TaxCategory: TaxStandard}, map[Market]Status{MarketMX: a, MarketCO: a, MarketPE: d}},
		{Product{ProductID: "PRD-008", Name: "Café molido 500 g", SKU: "CAF-500", TaxCategory: TaxStandard}, all(a)},
		{Product{ProductID: "PRD-009", Name: "Pan de molde 600 g", SKU: "PAN-600", TaxCategory: TaxExempt}, map[Market]Status{MarketCO: a, MarketPE: a}},
		{Product{ProductID: "PRD-010", Name: "Atún en lata 170 g", SKU: "ATU-170", TaxCategory: TaxReduced}, map[Market]Status{MarketMX: a, MarketCO: a}},
		{Product{ProductID: "PRD-011", Name: "Jabón de tocador x3", SKU: "JAB-3PK", TaxCategory: TaxStandard}, map[Market]Status{MarketCO: d, MarketPE: a}},
		{Product{ProductID: "PRD-012", Name: "Azúcar 1 kg", SKU: "AZU-1KG", TaxCategory: TaxReduced}, all(a)},
		// Producto de demo: con simulación activa falla 2 de cada 3 llamadas (ver internal/simulation).
		{Product{ProductID: "PRD-FLAKY-503", Name: "Producto inestable (demo)", SKU: "FLK-503", TaxCategory: TaxStandard}, all(a)},
	}
}
