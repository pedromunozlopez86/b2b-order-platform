import { Injectable } from '@nestjs/common';
import { ClientNotFoundError, type Client } from './domain/client.js';
import { ClientsRepository } from './clients.repository.js';

@Injectable()
export class ClientsService {
  constructor(private readonly repository: ClientsRepository) {}

  async getById(clientId: string): Promise<Client> {
    const client = await this.repository.findById(clientId);
    if (!client) {
      throw new ClientNotFoundError(clientId);
    }
    return client;
  }
}
