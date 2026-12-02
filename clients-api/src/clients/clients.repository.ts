import type { Client } from './domain/client.js';

/**
 * Puerto de acceso a datos. Es una clase abstracta para servir de token de inyección:
 * cambiar la implementación en memoria por una real (Mongo, Postgres, otro servicio)
 * solo toca el provider en ClientsModule.
 */
export abstract class ClientsRepository {
  abstract findById(clientId: string): Promise<Client | undefined>;
}
