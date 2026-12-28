import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { MASTERDATA_ROUTES } from '../masterdata.routes';

/** Màn hình của phân hệ Danh mục chạy thật trên HTTP giả, cho test. */
export function masterdataScreen(...permissions: string[]): Screen {
  return new Screen([{ path: 'masterdata', children: MASTERDATA_ROUTES }], permissions, [provideMepUi()]);
}

export { pageOf, pick, select } from '@core/testing/forms';
