import type { CallHandler, ExecutionContext } from '@nestjs/common';
import { EventEmitter } from 'node:events';
import { firstValueFrom, of } from 'rxjs';
import { FailureSimulationInterceptor } from './failure-simulation.interceptor.js';
import { ApiError } from '../common/errors/api-error.js';

function request(clientId: string, header?: string) {
  const req = Object.assign(new EventEmitter(), {
    params: { clientId },
    header: (name: string) => (name === 'x-simulate-error' ? header : undefined),
  });
  const ctx = { switchToHttp: () => ({ getRequest: () => req }) } as unknown as ExecutionContext;
  return { req, ctx };
}

const next: CallHandler = { handle: () => of('real') };

function statusOf(fn: () => unknown): number | 'ok' {
  try {
    fn();
    return 'ok';
  } catch (e) {
    return (e as ApiError).status;
  }
}

describe('FailureSimulationInterceptor', () => {
  const enabled = () => new FailureSimulationInterceptor({ port: 0, simulationEnabled: true, simulatedTimeoutMs: 20 });

  it('is a no-op when disabled', async () => {
    const interceptor = new FailureSimulationInterceptor({ port: 0, simulationEnabled: false, simulatedTimeoutMs: 20 });
    await expect(firstValueFrom(interceptor.intercept(request('CLI-ERR-503').ctx, next))).resolves.toBe('real');
  });

  it.each([
    ['404', 404],
    ['429', 429],
    ['500', 500],
    ['502', 502],
    ['503', 503],
    ['teapot', 400],
  ])('header %s -> %i', (header, status) => {
    expect(statusOf(() => enabled().intercept(request('CLI-99821', header).ctx, next))).toBe(status);
  });

  it('reserved ids trigger failures', () => {
    expect(statusOf(() => enabled().intercept(request('CLI-ERR-429').ctx, next))).toBe(429);
  });

  it('flaky id fails twice then succeeds, cyclically', () => {
    const interceptor = enabled();
    const results = Array.from({ length: 6 }, () => statusOf(() => interceptor.intercept(request('CLI-FLAKY-503').ctx, next)));
    expect(results).toEqual([503, 503, 'ok', 503, 503, 'ok']);
  });

  it('timeout answers 504 after the configured delay', async () => {
    await expect(firstValueFrom(enabled().intercept(request('CLI-ERR-TIMEOUT').ctx, next))).rejects.toMatchObject({ status: 504 });
  });

  it('timeout releases resources when the client disconnects', async () => {
    const interceptor = new FailureSimulationInterceptor({ port: 0, simulationEnabled: true, simulatedTimeoutMs: 60_000 });
    const { req, ctx } = request('CLI-99821', 'timeout');
    const pending = firstValueFrom(interceptor.intercept(ctx, next));
    req.emit('close');
    await expect(pending).rejects.toMatchObject({ status: 503 });
  });
});
