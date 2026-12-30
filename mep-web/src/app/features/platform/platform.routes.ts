import { Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { PlatformHome } from './platform-home';

const rolePage = () => import('./roles/role-page').then((m) => m.RolePage);
const flowPage = () => import('./approval-flows/flow-page').then((m) => m.FlowPage);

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
  {
    path: 'approval-flows',
    canMatch: [requirePermission('platform.approval-flow:read')],
    data: { breadcrumb: 'Luồng duyệt' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./approval-flows/flows-page').then((m) => m.FlowsPage),
      },
      {
        path: 'new',
        canMatch: [requirePermission('platform.approval-flow:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm mới' },
        loadComponent: flowPage,
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: flowPage,
      },
    ],
  },
  {
    path: 'settings',
    canMatch: [requirePermission('platform.tenant-setting:read', 'sales.setting:read', 'purchasing.setting:read')],
    canDeactivate: [unsavedChangesGuard],
    data: { breadcrumb: 'Cài đặt' },
    loadComponent: () => import('./settings/settings-page').then((m) => m.SettingsPage),
  },
  {
    path: 'integration-jobs',
    canMatch: [requirePermission('platform.integration-job:read')],
    data: { breadcrumb: 'Việc gửi hệ thống ngoài' },
    loadComponent: () => import('./integration-jobs/integration-jobs-page').then((m) => m.IntegrationJobsPage),
  },
  {
    path: 'exceptions',
    canMatch: [requirePermission('platform.separation-exception:read')],
    data: { breadcrumb: 'Ngoại lệ' },
    loadComponent: () => import('./exceptions/exceptions-page').then((m) => m.ExceptionsPage),
  },
];
