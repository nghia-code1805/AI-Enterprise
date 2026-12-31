import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { FinanceHome } from './finance-home';

/** Route con của phân hệ Tài chính (nạp lazy từ `app.routes.ts`). */
export const FINANCE_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: FinanceHome },
  {
    path: 'cash-accounts',
    canMatch: [requirePermission('finance.cash-account:read')],
    data: { breadcrumb: 'Quỹ' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./cash/cash-accounts-page').then((m) => m.CashAccountsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('finance.cash-account:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm mới' },
        loadComponent: () => import('./cash/cash-account-page').then((m) => m.CashAccountPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./cash/cash-account-page').then((m) => m.CashAccountPage),
      },
    ],
  },
  {
    path: 'receipts',
    canMatch: [requirePermission('finance.receipt:read')],
    data: { breadcrumb: 'Phiếu thu' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./receipts/receipts-page').then((m) => m.ReceiptsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('finance.receipt:create', 'finance.bank-receipt:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./receipts/receipt-new-page').then((m) => m.ReceiptNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./receipts/receipt-page').then((m) => m.ReceiptPage),
      },
    ],
  },
  {
    path: 'payments',
    canMatch: [requirePermission('finance.payment:read')],
    data: { breadcrumb: 'Phiếu chi' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./payments/payments-page').then((m) => m.PaymentsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('finance.payment:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./payments/payment-new-page').then((m) => m.PaymentNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./payments/payment-page').then((m) => m.PaymentPage),
      },
    ],
  },
  {
    path: 'bank-statements',
    canMatch: [requirePermission('finance.bank-statement:read')],
    data: { breadcrumb: 'Sao kê ngân hàng' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./bank/statements-page').then((m) => m.StatementsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('finance.bank-statement:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Nạp từ tệp' },
        loadComponent: () => import('./bank/statement-import-page').then((m) => m.StatementImportPage),
      },
      {
        path: 'requests',
        data: { breadcrumb: 'Lấy từ ngân hàng' },
        loadComponent: () => import('./bank/statement-requests-page').then((m) => m.StatementRequestsPage),
      },
      {
        path: ':id',
        data: { breadcrumb: 'Đối chiếu' },
        loadComponent: () => import('./bank/statement-page').then((m) => m.StatementPage),
      },
    ],
  },
  {
    path: 'transfer-orders',
    canMatch: [requirePermission('finance.transfer-order:read')],
    data: { breadcrumb: 'Lệnh chuyển tiền' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./transfers/transfer-orders-page').then((m) => m.TransferOrdersPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('finance.transfer-order:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./transfers/transfer-new-page').then((m) => m.TransferNewPage),
      },
      {
        path: ':id',
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./transfers/transfer-page').then((m) => m.TransferPage),
      },
    ],
  },
];
