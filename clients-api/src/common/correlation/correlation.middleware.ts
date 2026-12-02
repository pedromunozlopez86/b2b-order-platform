import { Injectable, Logger, NestMiddleware } from '@nestjs/common';
import type { NextFunction, Request, Response } from 'express';
import { randomUUID } from 'node:crypto';

export const CORRELATION_HEADER = 'x-correlation-id';
const CORRELATION_KEY = Symbol('correlationId');

type CorrelatedRequest = Request & { [CORRELATION_KEY]?: string };

export function correlationIdOf(req: Request): string {
  return (req as CorrelatedRequest)[CORRELATION_KEY] ?? '';
}

/** Propaga X-Correlation-Id (order-processor envía el eventId) y emite un access log estructurado. */
@Injectable()
export class CorrelationMiddleware implements NestMiddleware {
  private readonly logger = new Logger('HTTP');

  use(req: Request, res: Response, next: NextFunction): void {
    const incoming = req.header(CORRELATION_HEADER);
    const id = incoming && incoming.length <= 128 ? incoming : randomUUID();
    (req as CorrelatedRequest)[CORRELATION_KEY] = id;
    res.setHeader('X-Correlation-Id', id);

    const start = process.hrtime.bigint();
    res.on('finish', () => {
      this.logger.log({
        msg: 'http_request',
        method: req.method,
        path: req.path,
        status: res.statusCode,
        durationMs: Number((process.hrtime.bigint() - start) / 1_000_000n),
        correlationId: id,
      });
    });
    next();
  }
}
