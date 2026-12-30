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
  {
    path: 'invoices',
    canMatch: [requirePermission('sales.invoice:read')],
    data: { breadcrumb: 'Hóa đơn bán' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./invoices/invoices-page').then((m) => m.InvoicesPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('sales.invoice:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./invoices/invoice-new-page').then((m) => m.InvoiceNewPage),
      },
      {
        path: ':id/replace',
        canMatch: [requirePermission('sales.invoice:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập thay thế' },
        loadComponent: () => import('./invoices/replacement-new-page').then((m) => m.ReplacementNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./invoices/invoice-page').then((m) => m.InvoicePage),
      },
    ],
  },
  {
    path: 'returns',
    canMatch: [requirePermission('sales.return:read')],
    data: { breadcrumb: 'Hàng trả lại, giảm giá' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./returns/returns-page').then((m) => m.ReturnsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('sales.return:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./returns/return-new-page').then((m) => m.ReturnNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./returns/return-page').then((m) => m.ReturnPage),
      },
    ],
  },
];
