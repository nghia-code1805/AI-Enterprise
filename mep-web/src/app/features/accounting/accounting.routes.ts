import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission, requirePermissionEverywhere } from '@core/session';
import { AccountingHome } from './accounting-home';
import { ASSET_META, CARD, EXPENSE_META } from './cards/card';
import { AssetCardApi, CardApi, ExpenseCardApi } from './cards/card-api';

/** Route con của phân hệ Kế toán (nạp lazy từ `app.routes.ts`). */
export const ACCOUNTING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: AccountingHome },
  {
    path: 'journal-vouchers',
    canMatch: [requirePermission('accounting.journal:read')],
    data: { breadcrumb: 'Phiếu kế toán' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./vouchers/vouchers-page').then((m) => m.VouchersPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('accounting.journal:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./vouchers/voucher-new-page').then((m) => m.VoucherNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./vouchers/voucher-page').then((m) => m.VoucherPage),
      },
    ],
  },
  {
    path: 'open-items',
    canMatch: [requirePermission('accounting.open-item:read')],
    data: { breadcrumb: 'Công nợ' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./open-items/open-items-page').then((m) => m.OpenItemsPage),
      },
      {
        path: 'clear',
        canMatch: [requirePermission('accounting.open-item:update')],
        data: { breadcrumb: 'Khớp công nợ' },
        loadComponent: () => import('./open-items/clear-page').then((m) => m.ClearPage),
      },
      {
        path: 'clearings/:id',
        data: { breadcrumb: 'Lần khớp' },
        loadComponent: () => import('./open-items/clearing-page').then((m) => m.ClearingPage),
      },
      {
        path: ':id',
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./open-items/open-item-page').then((m) => m.OpenItemPage),
      },
    ],
  },
  {
    path: 'nettings',
    canMatch: [requirePermission('accounting.netting:read')],
    data: { breadcrumb: 'Bù trừ công nợ' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./nettings/nettings-page').then((m) => m.NettingsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('accounting.netting:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./nettings/netting-new-page').then((m) => m.NettingNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./nettings/netting-page').then((m) => m.NettingPage),
      },
    ],
  },
  {
    path: 'fixed-assets',
    canMatch: [
      requirePermission(
        'accounting.fixed-asset:read',
        'accounting.asset-acquisition:read',
        'accounting.asset-disposal:read',
      ),
    ],
    data: { breadcrumb: 'Tài sản cố định' },
    providers: [
      { provide: CARD, useValue: ASSET_META },
      { provide: CardApi, useClass: AssetCardApi },
    ],
    children: [
      {
        path: '',
        pathMatch: 'full',
        canMatch: [requirePermission('accounting.fixed-asset:read')],
        loadComponent: () => import('./cards/cards-page').then((m) => m.CardsPage),
      },
      {
        path: 'acquisitions',
        canMatch: [requirePermission('accounting.asset-acquisition:read')],
        data: { breadcrumb: 'Ghi tăng' },
        children: [
          {
            path: '',
            pathMatch: 'full',
            loadComponent: () => import('./cards/sources-page').then((m) => m.SourcesPage),
          },
          {
            path: 'new',
            canMatch: [requirePermission('accounting.asset-acquisition:create')],
            canDeactivate: [unsavedChangesGuard],
            data: { breadcrumb: 'Lập mới' },
            loadComponent: () => import('./cards/source-new-page').then((m) => m.SourceNewPage),
          },
          {
            path: ':id',
            canDeactivate: [unsavedChangesGuard],
            data: { breadcrumb: 'Chi tiết' },
            loadComponent: () => import('./cards/source-page').then((m) => m.SourcePage),
          },
        ],
      },
      {
        path: 'disposals',
        canMatch: [requirePermission('accounting.asset-disposal:read')],
        data: { breadcrumb: 'Ghi giảm' },
        children: [
          {
            path: '',
            pathMatch: 'full',
            loadComponent: () => import('./disposals/disposals-page').then((m) => m.DisposalsPage),
          },
          {
            path: 'new',
            canMatch: [requirePermission('accounting.asset-disposal:create')],
            canDeactivate: [unsavedChangesGuard],
            data: { breadcrumb: 'Lập mới' },
            loadComponent: () => import('./disposals/disposal-new-page').then((m) => m.DisposalNewPage),
          },
          {
            path: ':id',
            canDeactivate: [unsavedChangesGuard],
            data: { breadcrumb: 'Chi tiết' },
            loadComponent: () => import('./disposals/disposal-page').then((m) => m.DisposalPage),
          },
        ],
      },
      {
        path: ':id',
        canMatch: [requirePermission('accounting.fixed-asset:read')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./cards/card-page').then((m) => m.CardPage),
      },
    ],
  },
  {
    path: 'deferred-expenses',
    canMatch: [requirePermission('accounting.deferred-expense:read', 'accounting.expense-recognition:read')],
    data: { breadcrumb: 'Chi phí chờ phân bổ' },
    providers: [
      { provide: CARD, useValue: EXPENSE_META },
      { provide: CardApi, useClass: ExpenseCardApi },
    ],
    children: [
      {
        path: '',
        pathMatch: 'full',
        canMatch: [requirePermission('accounting.deferred-expense:read')],
        loadComponent: () => import('./cards/cards-page').then((m) => m.CardsPage),
      },
      {
        path: 'recognitions',
        canMatch: [requirePermission('accounting.expense-recognition:read')],
        data: { breadcrumb: 'Ghi nhận' },
        children: [
          {
            path: '',
            pathMatch: 'full',
            loadComponent: () => import('./cards/sources-page').then((m) => m.SourcesPage),
          },
          {
            path: 'new',
            canMatch: [requirePermission('accounting.expense-recognition:create')],
            canDeactivate: [unsavedChangesGuard],
            data: { breadcrumb: 'Lập mới' },
            loadComponent: () => import('./cards/source-new-page').then((m) => m.SourceNewPage),
          },
          {
            path: ':id',
            canDeactivate: [unsavedChangesGuard],
            data: { breadcrumb: 'Chi tiết' },
            loadComponent: () => import('./cards/source-page').then((m) => m.SourcePage),
          },
        ],
      },
      {
        path: ':id',
        canMatch: [requirePermission('accounting.deferred-expense:read')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./cards/card-page').then((m) => m.CardPage),
      },
    ],
  },
  {
    path: 'opening-balance',
    canMatch: [requirePermissionEverywhere('accounting.opening-balance:read')],
    data: { breadcrumb: 'Số dư đầu kỳ' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        canDeactivate: [unsavedChangesGuard],
        loadComponent: () => import('./opening/opening-page').then((m) => m.OpeningPage),
      },
      {
        path: ':id',
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./opening/opening-balance-page').then((m) => m.OpeningBalancePage),
      },
    ],
  },
  {
    path: 'posting-events',
    canMatch: [requirePermission('accounting.posting-event:read')],
    data: { breadcrumb: 'Hạch toán lỗi' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./posting-events/posting-events-page').then((m) => m.PostingEventsPage),
      },
      {
        path: ':id',
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./posting-events/posting-event-page').then((m) => m.PostingEventPage),
      },
    ],
  },
  {
    path: 'entries',
    canMatch: [requirePermissionEverywhere('accounting.journal:read')],
    data: { breadcrumb: 'Sổ cái' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./entries/entries-page').then((m) => m.EntriesPage),
      },
      {
        path: ':id',
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./entries/entry-page').then((m) => m.EntryPage),
      },
    ],
  },
  {
    path: 'accounts',
    canMatch: [requirePermission('accounting.account:read')],
    data: { breadcrumb: 'Hệ thống tài khoản' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./accounts/accounts-page').then((m) => m.AccountsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('accounting.account:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm mới' },
        loadComponent: () => import('./accounts/account-page').then((m) => m.AccountPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./accounts/account-page').then((m) => m.AccountPage),
      },
    ],
  },
  {
    path: 'posting-rules',
    canMatch: [requirePermission('accounting.posting-rule:read')],
    data: { breadcrumb: 'Quy tắc hạch toán' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./posting-rules/posting-rules-page').then((m) => m.PostingRulesPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('accounting.posting-rule:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm mới' },
        loadComponent: () => import('./posting-rules/posting-rule-new-page').then((m) => m.PostingRuleNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./posting-rules/posting-rule-page').then((m) => m.PostingRulePage),
      },
    ],
  },
];
