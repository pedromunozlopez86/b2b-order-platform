import type { ArgumentsHost } from '@nestjs/common';
import { NotFoundException } from '@nestjs/common';
import { ApiExceptionFilter } from './api-exception.filter.js';
import { ApiError, ErrorCode } from './api-error.js';
import { ClientNotFoundError } from '../../clients/domain/client.js';

function hostFor() {
  const res = {
    headersSent: false,
    headers: {} as Record<string, string>,
    statusCode: 0,
    body: undefined as unknown,
    setHeader(k: string, v: string) {
      this.headers[k] = v;
    },
    status(code: number) {
      this.statusCode = code;
      return this;
    },
    json(b: unknown) {
      this.body = b;
      return this;
    },
  };
  const req = { path: '/clients/X' };
  const host = { switchToHttp: () => ({ getRequest: () => req, getResponse: () => res }) } as unknown as ArgumentsHost;
  return { host, res };
}

describe('ApiExceptionFilter', () => {
  const filter = new ApiExceptionFilter();

  it.each([
    [new ClientNotFoundError('CLI-1'), 404, ErrorCode.CLIENT_NOT_FOUND],
    [new ApiError(400, ErrorCode.VALIDATION_ERROR, 'bad'), 400, ErrorCode.VALIDATION_ERROR],
    [new ApiError(503, ErrorCode.SERVICE_UNAVAILABLE, 'down'), 503, ErrorCode.SERVICE_UNAVAILABLE],
    [new NotFoundException(), 404, ErrorCode.NOT_FOUND],
  ])('maps %o to %i %s with the common contract', (error, status, code) => {
    const { host, res } = hostFor();
    filter.catch(error, host);
    expect(res.statusCode).toBe(status);
    expect(res.body).toMatchObject({ code, status, path: '/clients/X' });
    expect(res.body).toHaveProperty('timestamp');
    expect(res.body).toHaveProperty('traceId');
  });

  it('adds Retry-After to 429', () => {
    const { host, res } = hostFor();
    filter.catch(new ApiError(429, ErrorCode.RATE_LIMITED, 'slow down'), host);
    expect(res.headers['Retry-After']).toBe('1');
  });

  it('never leaks internal error details', () => {
    const { host, res } = hostFor();
    filter.catch(new Error('mongodb://user:secret@host failed'), host);
    expect(res.statusCode).toBe(500);
    expect(JSON.stringify(res.body)).not.toContain('secret');
  });
});
