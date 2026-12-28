import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { PlatformHome } from './platform-home';

const rolePage = () => import('./roles/role-page').then((m) => m.RolePage);

/** Route con của phân hệ Quản trị hệ thống (nạp lazy từ `app.routes.ts`). */
export const PLATFORM_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: PlatformHome },
  {
    path: 'users',
    canMatch: [requirePermission('platform.user:read')],
    data: { breadcrumb: 'Người dùng' },
    children: [
      { path: '', pathMatch: 'full', loadComponent: () => import('./users/users-page').then((m) => m.UsersPage) },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./users/user-page').then((m) => m.UserPage),
      },
    ],
  },
  {
    path: 'roles',
    canMatch: [requirePermission('platform.role:read')],
    data: { breadcrumb: 'Vai trò' },
    children: [
      { path: '', pathMatch: 'full', loadComponent: () => import('./roles/roles-page').then((m) => m.RolesPage) },
      {
        path: 'new',
        canMatch: [requirePermission('platform.role:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm mới' },
        loadComponent: rolePage,
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: rolePage,
      },
    ],
  },
  {
    path: 'account-requests',
    canMatch: [requirePermission('platform.account-request:read')],
    data: { breadcrumb: 'Yêu cầu tài khoản' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./account-requests/account-requests-page').then((m) => m.AccountRequestsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('platform.account-request:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm người dùng' },
        loadComponent: () => import('./account-requests/account-request-new-page').then((m) => m.AccountRequestNewPage),
      },
    ],
  },
];
