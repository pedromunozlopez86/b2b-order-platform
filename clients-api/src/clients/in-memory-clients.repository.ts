import { Injectable } from '@nestjs/common';
import type { Client } from './domain/client.js';
import { ClientsRepository } from './clients.repository.js';

export const SEED_CLIENTS: readonly Client[] = Object.freeze([
  { clientId: 'CLI-99821', name: 'Distribuidora Central', status: 'ACTIVE', segment: 'WHOLESALE', taxRegime: 'GENERAL', market: 'MX' },
  { clientId: 'CLI-10002', name: 'Abarrotes La Esquina', status: 'ACTIVE', segment: 'RETAIL', taxRegime: 'SIMPLIFIED', market: 'MX' },
  { clientId: 'CLI-10003', name: 'Comercializadora del Norte', status: 'BLOCKED', segment: 'WHOLESALE', taxRegime: 'GENERAL', market: 'MX' },
  { clientId: 'CLI-20001', name: 'Mayorista Andino', status: 'ACTIVE', segment: 'WHOLESALE', taxRegime: 'GENERAL', market: 'CO' },
  { clientId: 'CLI-20002', name: 'Fundación Alimentos Solidarios', status: 'ACTIVE', segment: 'RETAIL', taxRegime: 'EXEMPT', market: 'CO' },
  { clientId: 'CLI-30001', name: 'Distribuidora Lima Sur', status: 'ACTIVE', segment: 'WHOLESALE', taxRegime: 'GENERAL', market: 'PE' },
  { clientId: 'CLI-30002', name: 'Bodega El Puerto', status: 'BLOCKED', segment: 'RETAIL', taxRegime: 'SIMPLIFIED', market: 'PE' },
  { clientId: 'CLI-30003', name: 'Cooperativa Agraria del Sur', status: 'ACTIVE', segment: 'WHOLESALE', taxRegime: 'EXEMPT', market: 'PE' },
  // Cliente de demo: con simulación activa falla 2 de cada 3 llamadas.
  { clientId: 'CLI-FLAKY-503', name: 'Cliente inestable (demo)', status: 'ACTIVE', segment: 'WHOLESALE', taxRegime: 'GENERAL', market: 'MX' },
]);

@Injectable()
export class InMemoryClientsRepository extends ClientsRepository {
  private readonly byId: ReadonlyMap<string, Client>;

  constructor(seed: readonly Client[] = SEED_CLIENTS) {
    super();
    this.byId = new Map(seed.map((c) => [c.clientId, c]));
  }

  findById(clientId: string): Promise<Client | undefined> {
    return Promise.resolve(this.byId.get(clientId));
  }
}
