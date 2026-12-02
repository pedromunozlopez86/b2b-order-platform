import { INestApplication, ValidationPipe } from '@nestjs/common';
import { ApiError, ErrorCode } from './common/errors/api-error.js';

/** Configuración compartida por main.ts y las pruebas e2e (evita divergencias). */
export function configureApp(app: INestApplication): INestApplication {
  app.useGlobalPipes(
    new ValidationPipe({
      whitelist: true,
      forbidNonWhitelisted: true,
      exceptionFactory: (errors) =>
        new ApiError(
          400,
          ErrorCode.VALIDATION_ERROR,
          errors.flatMap((e) => Object.values(e.constraints ?? {})).join('; ') || 'invalid request',
        ),
    }),
  );
  app.enableShutdownHooks();
  return app;
}
