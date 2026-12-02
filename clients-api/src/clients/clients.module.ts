import { Module } from '@nestjs/common';
import { ClientsController } from './clients.controller.js';
import { ClientsService } from './clients.service.js';
import { ClientsRepository } from './clients.repository.js';
import { InMemoryClientsRepository } from './in-memory-clients.repository.js';

@Module({
  controllers: [ClientsController],
  providers: [ClientsService, { provide: ClientsRepository, useFactory: () => new InMemoryClientsRepository() }],
})
export class ClientsModule {}
