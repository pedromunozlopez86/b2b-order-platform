import { ConsoleLogger } from '@nestjs/common';
import { NestFactory } from '@nestjs/core';
import { AppModule } from './app.module.js';
import { configureApp } from './app.setup.js';
import { loadConfig } from './config/app-config.js';

async function bootstrap(): Promise<void> {
  const config = loadConfig();
  const app = await NestFactory.create(AppModule, {
    logger: new ConsoleLogger({ json: true, prefix: 'clients-api' }),
  });
  configureApp(app);
  if (config.simulationEnabled) {
    new ConsoleLogger('Bootstrap', { json: true }).warn({ msg: 'failure simulation ENABLED', simulatedTimeoutMs: config.simulatedTimeoutMs });
  }
  await app.listen(config.port);
}
await bootstrap();
