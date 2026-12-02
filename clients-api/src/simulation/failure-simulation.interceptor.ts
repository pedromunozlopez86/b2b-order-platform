import { CallHandler, ExecutionContext, Inject, Injectable, NestInterceptor } from '@nestjs/common';
import type { Request } from 'express';
import { Observable } from 'rxjs';
import { APP_CONFIG, type AppConfig } from '../config/app-config.js';
import { ApiError, codeForStatus, ErrorCode } from '../common/errors/api-error.js';

export const SIMULATE_HEADER = 'x-simulate-error';
const SUPPORTED = new Set(['400', '404', '429', '500', '502', '503', 'timeout']);

/**
 * Simulación determinista de fallos, fuera del controller y desactivada por defecto.
 * - Header X-Simulate-Error: 400 | 404 | 429 | 500 | 502 | 503 | timeout
 * - IDs reservados: <PREFIX>-ERR-<CODE|TIMEOUT>
 * - <PREFIX>-FLAKY-503: falla las llamadas 1 y 2 de cada ciclo de 3.
 */
@Injectable()
export class FailureSimulationInterceptor implements NestInterceptor {
  private readonly counters = new Map<string, number>();

  constructor(@Inject(APP_CONFIG) private readonly config: AppConfig) {}

  decide(req: Request): string | undefined {
    const header = req.header(SIMULATE_HEADER)?.trim().toLowerCase();
    if (header) {
      return header;
    }
    const id = typeof req.params?.clientId === 'string' ? req.params.clientId : undefined;
    if (!id) {
      return undefined;
    }
    const idx = id.indexOf('-ERR-');
    if (idx >= 0) {
      return id.slice(idx + '-ERR-'.length).toLowerCase();
    }
    if (id.endsWith('-FLAKY-503')) {
      const n = (this.counters.get(id) ?? 0) + 1;
      this.counters.set(id, n);
      return n % 3 !== 0 ? '503' : undefined;
    }
    return undefined;
  }

  intercept(context: ExecutionContext, next: CallHandler): Observable<unknown> {
    if (!this.config.simulationEnabled) {
      return next.handle();
    }
    const req = context.switchToHttp().getRequest<Request>();
    const decision = this.decide(req);
    if (!decision) {
      return next.handle();
    }
    if (!SUPPORTED.has(decision)) {
      throw new ApiError(400, ErrorCode.VALIDATION_ERROR, `unsupported X-Simulate-Error value`);
    }
    if (decision === 'timeout') {
      return this.timeout(req);
    }
    const status = Number(decision);
    throw new ApiError(status, codeForStatus(status), `simulated failure ${decision}`);
  }

  /** Espera SIMULATED_TIMEOUT_MS sin responder; libera recursos si el cliente se desconecta. */
  private timeout(req: Request): Observable<never> {
    return new Observable<never>((subscriber) => {
      const timer = setTimeout(
        () => subscriber.error(new ApiError(504, ErrorCode.GATEWAY_TIMEOUT, 'simulated timeout')),
        this.config.simulatedTimeoutMs,
      );
      const onClose = () => {
        clearTimeout(timer);
        subscriber.error(new ApiError(503, ErrorCode.SERVICE_UNAVAILABLE, 'request canceled'));
      };
      req.once('close', onClose);
      return () => {
        clearTimeout(timer);
        req.off('close', onClose);
      };
    });
  }
}
