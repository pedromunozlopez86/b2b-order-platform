import { loadConfig } from './app-config.js';

describe('loadConfig', () => {
  it('uses safe defaults (simulation disabled)', () => {
    expect(loadConfig({})).toEqual({ port: 8082, simulationEnabled: false, simulatedTimeoutMs: 5000 });
  });

  it('rejects invalid values instead of silently defaulting', () => {
    expect(() => loadConfig({ PORT: 'abc' })).toThrow(/PORT/);
    expect(() => loadConfig({ FAILURE_SIMULATION_ENABLED: 'yes' })).toThrow(/FAILURE_SIMULATION_ENABLED/);
  });
});
