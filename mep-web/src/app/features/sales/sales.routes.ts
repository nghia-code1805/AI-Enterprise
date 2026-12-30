import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { SalesHome } from './sales-home';

/** Route con của phân hệ Bán hàng (nạp lazy từ `app.routes.ts`). */
export const SALES_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: SalesHome },
  {
    path: 'price-lists',
    canMatch: [requirePermission('sales.price-list:read')],
    data: { breadcrumb: 'Bảng giá' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./price-lists/price-lists-page').then((m) => m.PriceListsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('sales.price-list:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./price-lists/price-list-new-page').then((m) => m.PriceListNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./price-lists/price-list-page').then((m) => m.PriceListPage),
      },
    ],
  },
  {
    path: 'quotations',
    canMatch: [requirePermission('sales.quote:read')],
    data: { breadcrumb: 'Báo giá' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./quotations/quotations-page').then((m) => m.QuotationsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('sales.quote:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./quotations/quotation-new-page').then((m) => m.QuotationNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./quotations/quotation-page').then((m) => m.QuotationPage),
      },
    ],
  },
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
