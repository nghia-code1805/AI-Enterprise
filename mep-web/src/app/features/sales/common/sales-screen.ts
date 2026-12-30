import { MfaGate } from '@core/session';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { SALES_ROUTES } from '../sales.routes';

/** Dùng chung cho test của các màn hình bán hàng. */
export const salesScreen = (permissions: readonly string[]): Screen =>
  new Screen([{ path: 'sales', children: SALES_ROUTES }], permissions, [
    provideMepUi(),
    { provide: MfaGate, useValue: { ensure: () => Promise.resolve(true), require: () => Promise.resolve(true) } },
  ]);
