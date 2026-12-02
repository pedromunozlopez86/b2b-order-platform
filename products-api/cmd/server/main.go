package main

import (
	"context"
	"errors"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/b2b-order-platform/products-api/internal/config"
	"github.com/b2b-order-platform/products-api/internal/httpapi"
	"github.com/b2b-order-platform/products-api/internal/product"
	"github.com/b2b-order-platform/products-api/internal/simulation"
)

func main() {
	// "server healthcheck": sonda para Docker en una imagen distroless (sin curl).
	if len(os.Args) > 1 && os.Args[1] == "healthcheck" {
		os.Exit(healthcheck())
	}
	if err := run(); err != nil {
		slog.Error("server stopped with error", "error", err)
		os.Exit(1)
	}
}

func healthcheck() int {
	port := os.Getenv("PORT")
	if port == "" {
		port = "8081"
	}
	client := http.Client{Timeout: 2 * time.Second}
	resp, err := client.Get("http://127.0.0.1:" + port + "/health")
	if err != nil {
		return 1
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return 1
	}
	return 0
}

func run() error {
	cfg, err := config.Load()
	if err != nil {
		return err
	}
	var level slog.Level
	_ = level.UnmarshalText([]byte(cfg.LogLevel))
	logger := slog.New(slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: level})).With("service", "products-api")
	slog.SetDefault(logger)

	// Cancela el contexto raíz con SIGINT/SIGTERM: base del apagado controlado.
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	handler := httpapi.NewHandler(product.NewMemoryRepository(), logger)
	var middleware []httpapi.Middleware
	if cfg.SimulationEnabled {
		middleware = append(middleware, simulation.New(cfg.SimulatedTimeout, "productId").Middleware)
		logger.Warn("failure simulation ENABLED", "simulatedTimeout", cfg.SimulatedTimeout.String())
	}

	srv := &http.Server{
		Addr:              ":" + cfg.Port,
		Handler:           handler.Routes(middleware...),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       10 * time.Second,
		WriteTimeout:      cfg.SimulatedTimeout + 10*time.Second,
		IdleTimeout:       60 * time.Second,
		// Las peticiones heredan ctx: al apagar, las esperas largas (timeout simulado) se cancelan.
		BaseContext: func(net.Listener) context.Context { return ctx },
	}

	errCh := make(chan error, 1)
	go func() {
		logger.Info("listening", "addr", srv.Addr)
		errCh <- srv.ListenAndServe()
	}()

	select {
	case err := <-errCh:
		if !errors.Is(err, http.ErrServerClosed) {
			return err
		}
		return nil
	case <-ctx.Done():
	}

	logger.Info("shutdown signal received, draining")
	handler.StartDraining()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), cfg.ShutdownTimeout)
	defer cancel()
	if err := srv.Shutdown(shutdownCtx); err != nil {
		return err
	}
	logger.Info("shutdown complete")
	return nil
}
