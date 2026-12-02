import { BeforeApplicationShutdown, Controller, Get, HttpCode, Res } from '@nestjs/common';
import type { Response } from 'express';

@Controller('health')
export class HealthController implements BeforeApplicationShutdown {
  private draining = false;

  /** Con SIGTERM, /health responde 503 para que el balanceador drene el tráfico. */
  beforeApplicationShutdown(): void {
    this.draining = true;
  }

  @Get()
  @HttpCode(200)
  health(@Res({ passthrough: true }) res: Response): { status: string } {
    if (this.draining) {
      res.status(503);
      return { status: 'DRAINING' };
    }
    return { status: 'UP' };
  }
}
