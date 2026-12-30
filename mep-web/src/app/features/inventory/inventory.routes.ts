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
];
