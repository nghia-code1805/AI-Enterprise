import { MfaGate } from '@core/session';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { PURCHASING_ROUTES } from '../purchasing.routes';

/** Dùng chung cho test của các màn hình mua hàng. */
export const purchasingScreen = (permissions: readonly string[]): Screen =>
  new Screen([{ path: 'purchasing', children: PURCHASING_ROUTES }], permissions, [
    provideMepUi(),
    { provide: MfaGate, useValue: { ensure: () => Promise.resolve(true), require: () => Promise.resolve(true) } },
  ]);
