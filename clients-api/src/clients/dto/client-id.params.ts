import { Matches } from 'class-validator';

export const CLIENT_ID_PATTERN = /^[A-Z0-9][A-Z0-9-]{1,39}$/;

export class ClientIdParams {
  @Matches(CLIENT_ID_PATTERN, { message: 'clientId must match ^[A-Z0-9][A-Z0-9-]{1,39}$' })
  clientId!: string;
}
