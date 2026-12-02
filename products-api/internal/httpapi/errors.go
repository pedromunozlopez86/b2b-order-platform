package httpapi

import (
	"encoding/json"
	"log/slog"
	"net/http"
	"time"
)

// Códigos de error del contrato común (contracts/openapi/common-error.yaml).
const (
	CodeValidation         = "VALIDATION_ERROR"
	CodeProductNotFound    = "PRODUCT_NOT_FOUND"
	CodeNotFound           = "NOT_FOUND"
	CodeRateLimited        = "RATE_LIMITED"
	CodeInternal           = "INTERNAL_ERROR"
	CodeBadGateway         = "BAD_GATEWAY"
	CodeServiceUnavailable = "SERVICE_UNAVAILABLE"
	CodeGatewayTimeout     = "GATEWAY_TIMEOUT"
)

// ErrorBody es el contrato de error compartido con clients-api.
type ErrorBody struct {
	Code      string `json:"code"`
	Message   string `json:"message"`
	Status    int    `json:"status"`
	Path      string `json:"path"`
	TraceID   string `json:"traceId"`
	Timestamp string `json:"timestamp"`
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	if err := json.NewEncoder(w).Encode(v); err != nil {
		slog.Warn("response write failed", "error", err)
	}
}

// WriteError escribe el cuerpo de error estándar.
func WriteError(w http.ResponseWriter, r *http.Request, status int, code, message string) {
	if status == http.StatusTooManyRequests {
		w.Header().Set("Retry-After", "1")
	}
	writeJSON(w, status, ErrorBody{
		Code:      code,
		Message:   message,
		Status:    status,
		Path:      r.URL.Path,
		TraceID:   CorrelationID(r.Context()),
		Timestamp: time.Now().UTC().Format(time.RFC3339),
	})
}

// CodeForStatus traduce un status HTTP simulado o inesperado al código del contrato.
func CodeForStatus(status int) string {
	switch status {
	case http.StatusBadRequest:
		return CodeValidation
	case http.StatusNotFound:
		return CodeNotFound
	case http.StatusTooManyRequests:
		return CodeRateLimited
	case http.StatusBadGateway:
		return CodeBadGateway
	case http.StatusServiceUnavailable:
		return CodeServiceUnavailable
	case http.StatusGatewayTimeout:
		return CodeGatewayTimeout
	default:
		return CodeInternal
	}
}
