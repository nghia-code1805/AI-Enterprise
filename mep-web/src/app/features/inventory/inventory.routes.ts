import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { InventoryHome } from './inventory-home';

/** Route con của phân hệ Kho (nạp lazy từ `app.routes.ts`). */
export const INVENTORY_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: InventoryHome },
  {
    path: 'work',
    canMatch: [requirePermission('inventory.stock-move:create')],
    data: { breadcrumb: 'Việc của kho' },
    loadComponent: () => import('./work/work-page').then((m) => m.WorkPage),
  },
  {
    path: 'moves',
    canMatch: [requirePermission('inventory.stock-move:read')],
    data: { breadcrumb: 'Phiếu kho' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./moves/moves-page').then((m) => m.MovesPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('inventory.stock-move:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./moves/move-new-page').then((m) => m.MoveNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./moves/move-page').then((m) => m.MovePage),
      },
    ],
  },
  {
    path: 'balances',
    canMatch: [requirePermission('inventory.stock-balance:read')],
    data: { breadcrumb: 'Tồn kho' },
    loadComponent: () => import('./balances/balances-page').then((m) => m.BalancesPage),
  },
  {
    path: 'counts',
    canMatch: [requirePermission('inventory.stock-count:read')],
    data: { breadcrumb: 'Kiểm kê' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./counts/counts-page').then((m) => m.CountsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('inventory.stock-count:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Lập mới' },
        loadComponent: () => import('./counts/count-new-page').then((m) => m.CountNewPage),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./counts/count-page').then((m) => m.CountPage),
      },
    ],
  },
  {
    path: 'bin-transfers',
    canMatch: [requirePermission('inventory.bin-transfer:read')],
    data: { breadcrumb: 'Chuyển ô' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./bins/bin-transfers-page').then((m) => m.BinTransfersPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('inventory.bin-transfer:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chuyển ô mới' },
        loadComponent: () => import('./bins/bin-transfer-new-page').then((m) => m.BinTransferNewPage),
      },
    ],
  },
  {
    path: 'alerts',
    canMatch: [requirePermission('inventory.stock-balance:read')],
    data: { breadcrumb: 'Cảnh báo' },
    loadComponent: () => import('./alerts/alerts-page').then((m) => m.AlertsPage),
  },
  {
    path: 'labels',
    canMatch: [requirePermission('inventory.stock-balance:read')],
    data: { breadcrumb: 'In tem' },
    loadComponent: () => import('./labels/labels-page').then((m) => m.LabelsPage),
  },
  {
    path: 'settings',
    canMatch: [requirePermission('inventory.item-setting:read', 'inventory.costing-policy:read')],
    data: { breadcrumb: 'Cấu hình' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./settings/settings-page').then((m) => m.InventorySettingsPage),
      },
      {
        path: 'items/:warehouseId/:itemId',
        canMatch: [requirePermission('inventory.item-setting:update')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Mặt hàng ở kho' },
        loadComponent: () => import('./settings/item-setting-page').then((m) => m.ItemSettingPage),
      },
    ],
  },
];
