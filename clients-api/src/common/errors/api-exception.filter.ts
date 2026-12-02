import { ArgumentsHost, Catch, ExceptionFilter, HttpException, Logger } from '@nestjs/common';
import type { Request, Response } from 'express';
import { ClientNotFoundError } from '../../clients/domain/client.js';
import { correlationIdOf } from '../correlation/correlation.middleware.js';
import { ApiError, codeForStatus, ErrorCode, type ErrorBody } from './api-error.js';

/** Traduce cualquier error al contrato común. Nunca expone stack traces ni detalles internos. */
@Catch()
export class ApiExceptionFilter implements ExceptionFilter {
  private readonly logger = new Logger(ApiExceptionFilter.name);

  catch(exception: unknown, host: ArgumentsHost): void {
    const http = host.switchToHttp();
    const req = http.getRequest<Request>();
    const res = http.getResponse<Response>();
    const { status, code, message } = this.classify(exception);

    if (status >= 500 && !(exception instanceof ApiError)) {
      this.logger.error({ msg: 'unhandled error', path: req.path, correlationId: correlationIdOf(req), error: String(exception) });
    }
    if (status === 429) {
      res.setHeader('Retry-After', '1');
    }
    const body: ErrorBody = {
      code,
      message,
      status,
      path: req.path,
      traceId: correlationIdOf(req),
      timestamp: new Date().toISOString(),
    };
    if (!res.headersSent) {
      res.status(status).json(body);
    }
  }

  private classify(exception: unknown): { status: number; code: ErrorCode; message: string } {
    if (exception instanceof ApiError) {
      return { status: exception.status, code: exception.code, message: exception.message };
    }
    if (exception instanceof ClientNotFoundError) {
      return { status: 404, code: ErrorCode.CLIENT_NOT_FOUND, message: exception.message };
    }
    if (exception instanceof HttpException) {
      const status = exception.getStatus();
      return { status, code: codeForStatus(status), message: status === 404 ? 'route not found' : exception.message };
    }
    return { status: 500, code: ErrorCode.INTERNAL_ERROR, message: 'unexpected error' };
  }
}
