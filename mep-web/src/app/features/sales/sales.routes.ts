import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { SalesHome } from './sales-home';

/** Route con của phân hệ Bán hàng (nạp lazy từ `app.routes.ts`). */
export const SALES_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: SalesHome },
  {
    path: 'orders',
    canMatch: [requirePermission('sales.order:read')],
    data: { breadcrumb: 'Đơn bán' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./orders/orders-page').then((m) => m.OrdersPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('sales.order:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./orders/order-new-page').then((m) => m.OrderNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./orders/order-page').then((m) => m.OrderPage),
      },
    ],
  },
];
