import { Controller, Get, Param } from '@nestjs/common';
import { ClientsService } from './clients.service.js';
import { ClientIdParams } from './dto/client-id.params.js';
import type { Client } from './domain/client.js';

/** Solo transporte: valida (pipe global) y delega. Sin reglas ni datos. */
@Controller('clients')
export class ClientsController {
  constructor(private readonly clientsService: ClientsService) {}

  @Get(':clientId')
  getClient(@Param() params: ClientIdParams): Promise<Client> {
    return this.clientsService.getById(params.clientId);
  }
}
