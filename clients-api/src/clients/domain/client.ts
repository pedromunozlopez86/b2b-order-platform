export const CLIENT_STATUSES = ['ACTIVE', 'BLOCKED'] as const;
export const SEGMENTS = ['WHOLESALE', 'RETAIL'] as const;
export const TAX_REGIMES = ['GENERAL', 'SIMPLIFIED', 'EXEMPT'] as const;
export const MARKETS = ['MX', 'CO', 'PE'] as const;

export type ClientStatus = (typeof CLIENT_STATUSES)[number];
export type Segment = (typeof SEGMENTS)[number];
export type TaxRegime = (typeof TAX_REGIMES)[number];
export type Market = (typeof MARKETS)[number];

/** Contrato de GET /clients/:clientId (contracts/openapi/clients-api.yaml). */
export interface Client {
  readonly clientId: string;
  readonly name: string;
  readonly status: ClientStatus;
  readonly segment: Segment;
  readonly taxRegime: TaxRegime;
  readonly market: Market;
}

/** Error de aplicación independiente de HTTP; el filtro global lo traduce a 404. */
export class ClientNotFoundError extends Error {
  constructor(readonly clientId: string) {
    super(`client ${clientId} not found`);
    this.name = 'ClientNotFoundError';
  }
}
