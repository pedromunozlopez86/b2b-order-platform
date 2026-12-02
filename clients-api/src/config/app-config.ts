export interface AppConfig {
  readonly port: number;
  readonly simulationEnabled: boolean;
  readonly simulatedTimeoutMs: number;
}

export const APP_CONFIG = Symbol('APP_CONFIG');

function parseIntStrict(name: string, raw: string): number {
  const value = Number(raw);
  if (!Number.isInteger(value) || value < 0) {
    throw new Error(`${name} must be a non-negative integer, got "${raw}"`);
  }
  return value;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  const simulation = (env.FAILURE_SIMULATION_ENABLED ?? 'false').toLowerCase();
  if (simulation !== 'true' && simulation !== 'false') {
    throw new Error('FAILURE_SIMULATION_ENABLED must be true or false');
  }
  return {
    port: parseIntStrict('PORT', env.PORT ?? '8082'),
    simulationEnabled: simulation === 'true',
    simulatedTimeoutMs: parseIntStrict('SIMULATED_TIMEOUT_MS', env.SIMULATED_TIMEOUT_MS ?? '5000'),
  };
}
