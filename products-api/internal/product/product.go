// Package product contiene el modelo del catálogo y el puerto de consulta.
// No conoce HTTP: el transporte vive en internal/httpapi.
package product

import (
	"context"
	"errors"
)

type Market string

const (
	MarketMX Market = "MX"
	MarketCO Market = "CO"
	MarketPE Market = "PE"
)

// ParseMarket valida el mercado recibido por el transporte.
func ParseMarket(s string) (Market, bool) {
	switch m := Market(s); m {
	case MarketMX, MarketCO, MarketPE:
		return m, true
	default:
		return "", false
	}
}

type Status string

const (
	StatusActive       Status = "ACTIVE"
	StatusDiscontinued Status = "DISCONTINUED"
)

type TaxCategory string

const (
	TaxStandard TaxCategory = "STANDARD"
	TaxReduced  TaxCategory = "REDUCED"
	TaxExempt   TaxCategory = "EXEMPT"
)

// Product es la vista del producto en un mercado concreto.
type Product struct {
	ProductID   string      `json:"productId"`
	Name        string      `json:"name"`
	SKU         string      `json:"sku"`
	Status      Status      `json:"status"`
	TaxCategory TaxCategory `json:"taxCategory"`
}

// ErrNotFound indica que el producto no existe en el mercado solicitado.
var ErrNotFound = errors.New("product not found")

// Repository es el puerto de consulta. La implementación en memoria puede
// reemplazarse (Mongo, Postgres, caché) sin tocar el transporte ni los consumidores.
type Repository interface {
	FindByID(ctx context.Context, market Market, productID string) (Product, error)
}
