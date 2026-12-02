/** Contrato de error común con products-api (contracts/openapi/common-error.yaml). */
export interface ErrorBody {
  code: string;
  message: string;
  status: number;
  path: string;
  traceId: string;
  timestamp: string;
}

export const ErrorCode = {
  VALIDATION_ERROR: 'VALIDATION_ERROR',
  CLIENT_NOT_FOUND: 'CLIENT_NOT_FOUND',
  NOT_FOUND: 'NOT_FOUND',
  RATE_LIMITED: 'RATE_LIMITED',
  INTERNAL_ERROR: 'INTERNAL_ERROR',
  BAD_GATEWAY: 'BAD_GATEWAY',
  SERVICE_UNAVAILABLE: 'SERVICE_UNAVAILABLE',
  GATEWAY_TIMEOUT: 'GATEWAY_TIMEOUT',
} as const;
export type ErrorCode = (typeof ErrorCode)[keyof typeof ErrorCode];

export function codeForStatus(status: number): ErrorCode {
  switch (status) {
    case 400:
      return ErrorCode.VALIDATION_ERROR;
    case 404:
      return ErrorCode.NOT_FOUND;
    case 429:
      return ErrorCode.RATE_LIMITED;
    case 502:
      return ErrorCode.BAD_GATEWAY;
    case 503:
      return ErrorCode.SERVICE_UNAVAILABLE;
    case 504:
      return ErrorCode.GATEWAY_TIMEOUT;
    default:
      return ErrorCode.INTERNAL_ERROR;
  }
}

/** Error con semántica HTTP explícita, lanzado por la capa de transporte (validación, simulación). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: ErrorCode,
    message: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}
