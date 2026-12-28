import { Routes } from '@angular/router';
import { requirePermission } from '@core/session';
import { ImportsPage } from './imports-page';

/** Route con của trang nhập từ tệp (nạp lazy từ `app.routes.ts`). */
export const IMPORT_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: ImportsPage },
  {
    path: 'new/:kind',
    canMatch: [requirePermission('platform.import-batch:create')],
    data: { breadcrumb: 'Nạp tệp' },
    loadComponent: () => import('./import-new-page').then((m) => m.ImportNewPage),
  },
  {
    path: ':id',
    data: { breadcrumb: 'Chi tiết' },
    loadComponent: () => import('./import-batch-page').then((m) => m.ImportBatchPage),
  },
];
