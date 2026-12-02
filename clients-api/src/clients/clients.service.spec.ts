import { ClientsService } from './clients.service.js';
import { InMemoryClientsRepository } from './in-memory-clients.repository.js';
import { ClientNotFoundError, type Client } from './domain/client.js';

const client: Client = { clientId: 'CLI-1', name: 'Test', status: 'ACTIVE', segment: 'RETAIL', taxRegime: 'GENERAL', market: 'CO' };

describe('ClientsService', () => {
  const service = new ClientsService(new InMemoryClientsRepository([client]));

  it('returns the client when it exists', async () => {
    await expect(service.getById('CLI-1')).resolves.toEqual(client);
  });

  it('throws a transport-agnostic ClientNotFoundError when it does not exist', async () => {
    await expect(service.getById('CLI-404')).rejects.toBeInstanceOf(ClientNotFoundError);
  });
});
