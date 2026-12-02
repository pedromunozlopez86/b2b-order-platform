// Package config lee la configuración externalizada desde variables de entorno.
package config

import (
	"fmt"
	"os"
	"strconv"
	"time"
)

type Config struct {
	Port              string
	SimulationEnabled bool
	SimulatedTimeout  time.Duration
	ShutdownTimeout   time.Duration
	LogLevel          string
}

func Load() (Config, error) {
	c := Config{
		Port:     getenv("PORT", "8081"),
		LogLevel: getenv("LOG_LEVEL", "INFO"),
	}
	var err error
	if c.SimulationEnabled, err = strconv.ParseBool(getenv("FAILURE_SIMULATION_ENABLED", "false")); err != nil {
		return c, fmt.Errorf("FAILURE_SIMULATION_ENABLED: %w", err)
	}
	if c.SimulatedTimeout, err = time.ParseDuration(getenv("SIMULATED_TIMEOUT", "5s")); err != nil {
		return c, fmt.Errorf("SIMULATED_TIMEOUT: %w", err)
	}
	if c.ShutdownTimeout, err = time.ParseDuration(getenv("SHUTDOWN_TIMEOUT", "10s")); err != nil {
		return c, fmt.Errorf("SHUTDOWN_TIMEOUT: %w", err)
	}
	return c, nil
}

func getenv(key, def string) string {
	if v, ok := os.LookupEnv(key); ok && v != "" {
		return v
	}
	return def
}
