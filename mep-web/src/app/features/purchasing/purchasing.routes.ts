import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { PurchasingHome } from './purchasing-home';

/** Route con của phân hệ Mua hàng (nạp lazy từ `app.routes.ts`). */
export const PURCHASING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: PurchasingHome },
  {
    path: 'requisitions',
    canMatch: [requirePermission('purchasing.requisition:read')],
    data: { breadcrumb: 'Đề nghị mua' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./requisitions/requisitions-page').then((m) => m.RequisitionsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('purchasing.requisition:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./requisitions/requisition-new-page').then((m) => m.RequisitionNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./requisitions/requisition-page').then((m) => m.RequisitionPage),
      },
    ],
  },
  {
    path: 'rfqs',
    canMatch: [requirePermission('purchasing.rfq:read')],
    data: { breadcrumb: 'Yêu cầu báo giá' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./rfqs/rfqs-page').then((m) => m.RfqsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('purchasing.rfq:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./rfqs/rfq-new-page').then((m) => m.RfqNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./rfqs/rfq-page').then((m) => m.RfqPage),
      },
    ],
  },
  {
    path: 'orders',
    canMatch: [requirePermission('purchasing.order:read')],
    data: { breadcrumb: 'Đơn mua' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./orders/orders-page').then((m) => m.OrdersPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('purchasing.order:create')],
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
    canMatch: [requirePermission('purchasing.supplier-invoice:read')],
    data: { breadcrumb: 'Hóa đơn mua' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./invoices/invoices-page').then((m) => m.InvoicesPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('purchasing.supplier-invoice:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./invoices/invoice-new-page').then((m) => m.InvoiceNewPage),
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
    path: 'credit-notes',
    canMatch: [requirePermission('purchasing.supplier-credit-note:read')],
    data: { breadcrumb: 'Giảm công nợ nhà cung cấp' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./credit-notes/credit-notes-page').then((m) => m.CreditNotesPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('purchasing.supplier-credit-note:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./credit-notes/credit-note-new-page').then((m) => m.CreditNoteNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./credit-notes/credit-note-page').then((m) => m.CreditNotePage),
      },
    ],
  },
];
