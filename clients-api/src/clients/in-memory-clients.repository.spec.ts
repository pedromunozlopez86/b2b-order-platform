import { InMemoryClientsRepository, SEED_CLIENTS } from './in-memory-clients.repository.js';
import { MARKETS } from './domain/client.js';

describe('InMemoryClientsRepository', () => {
  it('seeds at least 6 clients spread across MX, CO and PE', () => {
    expect(SEED_CLIENTS.length).toBeGreaterThanOrEqual(6);
    for (const market of MARKETS) {
      expect(SEED_CLIENTS.some((c) => c.market === market)).toBe(true);
    }
  });

  it('includes the reference client of the contract example', async () => {
    await expect(new InMemoryClientsRepository().findById('CLI-99821')).resolves.toMatchObject({
      status: 'ACTIVE',
      segment: 'WHOLESALE',
      taxRegime: 'GENERAL',
      market: 'MX',
    });
  });

  it('returns undefined for unknown ids', async () => {
    await expect(new InMemoryClientsRepository().findById('CLI-00000')).resolves.toBeUndefined();
  });
});
