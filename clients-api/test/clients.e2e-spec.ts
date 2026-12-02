import { Test } from '@nestjs/testing';
import type { INestApplication } from '@nestjs/common';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { AppModule } from '../src/app.module.js';
import { configureApp } from '../src/app.setup.js';
import { APP_CONFIG } from '../src/config/app-config.js';

describe('clients-api (e2e)', () => {
  let app: INestApplication<App>;

  beforeAll(async () => {
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] })
      .overrideProvider(APP_CONFIG)
      .useValue({ port: 0, simulationEnabled: true, simulatedTimeoutMs: 50 })
      .compile();
    app = configureApp(moduleRef.createNestApplication({ logger: false }));
    await app.init();
  });

  afterAll(async () => {
    await app.close();
  });

  const expectErrorContract = (body: Record<string, unknown>, status: number, code: string) => {
    expect(body).toMatchObject({ status, code });
    for (const key of ['message', 'path', 'traceId', 'timestamp']) {
      expect(body[key]).toEqual(expect.any(String));
    }
  };

  it('GET /clients/:clientId returns the contract', async () => {
    const res = await request(app.getHttpServer()).get('/clients/CLI-99821').set('X-Correlation-Id', 'evt-1').expect(200);
    expect(res.headers['x-correlation-id']).toBe('evt-1');
    expect(res.body).toEqual({
      clientId: 'CLI-99821',
      name: 'Distribuidora Central',
      status: 'ACTIVE',
      segment: 'WHOLESALE',
      taxRegime: 'GENERAL',
      market: 'MX',
    });
  });

  it('404 CLIENT_NOT_FOUND for unknown clients', async () => {
    const res = await request(app.getHttpServer()).get('/clients/CLI-00000').set('X-Correlation-Id', 'evt-2').expect(404);
    expectErrorContract(res.body, 404, 'CLIENT_NOT_FOUND');
    expect(res.body.traceId).toBe('evt-2');
  });

  it('400 VALIDATION_ERROR for malformed ids', async () => {
    const res = await request(app.getHttpServer()).get('/clients/cli%20bad').expect(400);
    expectErrorContract(res.body, 400, 'VALIDATION_ERROR');
  });

  it('404 NOT_FOUND for unknown routes, same contract', async () => {
    const res = await request(app.getHttpServer()).get('/nope').expect(404);
    expectErrorContract(res.body, 404, 'NOT_FOUND');
  });

  it('simulates 429 with Retry-After and 503 via reserved id', async () => {
    const limited = await request(app.getHttpServer()).get('/clients/CLI-99821').set('X-Simulate-Error', '429').expect(429);
    expect(limited.headers['retry-after']).toBe('1');
    expectErrorContract(limited.body, 429, 'RATE_LIMITED');
    await request(app.getHttpServer()).get('/clients/CLI-ERR-503').expect(503);
  });

  it('simulates a timeout', async () => {
    await request(app.getHttpServer()).get('/clients/CLI-ERR-TIMEOUT').expect(504);
  });

  it('GET /health', async () => {
    await request(app.getHttpServer()).get('/health').expect(200, { status: 'UP' });
  });
});
