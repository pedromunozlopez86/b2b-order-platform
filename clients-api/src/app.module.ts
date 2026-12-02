import { MiddlewareConsumer, Module, NestModule } from '@nestjs/common';
import { APP_FILTER, APP_INTERCEPTOR } from '@nestjs/core';
import { ClientsModule } from './clients/clients.module.js';
import { HealthController } from './health/health.controller.js';
import { ApiExceptionFilter } from './common/errors/api-exception.filter.js';
import { CorrelationMiddleware } from './common/correlation/correlation.middleware.js';
import { FailureSimulationInterceptor } from './simulation/failure-simulation.interceptor.js';
import { APP_CONFIG, loadConfig } from './config/app-config.js';

@Module({
  imports: [ClientsModule],
  controllers: [HealthController],
  providers: [
    { provide: APP_CONFIG, useFactory: () => loadConfig() },
    { provide: APP_FILTER, useClass: ApiExceptionFilter },
    { provide: APP_INTERCEPTOR, useClass: FailureSimulationInterceptor },
  ],
})
export class AppModule implements NestModule {
  configure(consumer: MiddlewareConsumer): void {
    consumer.apply(CorrelationMiddleware).forRoutes('*path');
  }
}
