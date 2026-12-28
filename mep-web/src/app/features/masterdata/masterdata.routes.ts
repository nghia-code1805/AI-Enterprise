import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { MasterdataHome } from './masterdata-home';

/** Route con của phân hệ Danh mục (nạp lazy từ `app.routes.ts`). */
export const MASTERDATA_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: MasterdataHome },
  {
    path: 'customers',
    canMatch: [requirePermission('masterdata.customer:read')],
    data: { breadcrumb: 'Khách hàng' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./customers/customers-page').then((m) => m.CustomersPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('masterdata.customer:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm mới' },
        loadComponent: () => import('./customers/customer-new-page').then((m) => m.CustomerNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./customers/customer-page').then((m) => m.CustomerPage),
      },
    ],
  },
];
